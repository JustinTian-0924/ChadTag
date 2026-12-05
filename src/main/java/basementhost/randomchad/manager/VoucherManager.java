package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.storage.RecordStore;
import basementhost.randomchad.util.TimedTagText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import java.util.logging.Level;

// Inventory and permissions stay on the server thread. MariaDB confirms writes in the background.
public final class VoucherManager {
    private final ChadTag plugin;
    private final RecordStore<TitleVoucher> store;
    private final MariaDbProfiles remote;
    private final NamespacedKey key;
    private final Set<UUID> pendingRedemptions = new HashSet<>();

    public VoucherManager(ChadTag plugin, RecordStore<TitleVoucher> store, MariaDbProfiles remote) {
        this.plugin = plugin;
        this.store = store;
        this.remote = remote;
        this.key = new NamespacedKey(plugin, "voucher-id");
    }

    public CompletableFuture<IssueResult> give(Player player, TagDefinition tag, long durationMillis) throws IOException {
        var inventory = player.getInventory();
        if (freeSlot(inventory) < 0) {
            return CompletableFuture.completedFuture(IssueResult.INVENTORY_FULL);
        }

        TitleVoucher voucher = new TitleVoucher(UUID.randomUUID(), tag.id(), durationMillis, null, false);
        var language = plugin.getLanguageManager();
        Component kind = durationMillis == 0 ? language.getMessage("voucher.permanent")
                : TimedTagText.duration(language, durationMillis / 1000);
        ItemStack item = new ItemStack(Material.PAPER);
        boolean decorated = item.editMeta(meta -> {
            meta.displayName(language.getMessage("voucher.item", Map.of("name", tag.name())).decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(
                    language.getMessage("voucher.reward", Map.of(), Map.of("duration", kind)).decoration(TextDecoration.ITALIC, false),
                    language.getMessage("voucher.hint").decoration(TextDecoration.ITALIC, false)));
            meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, voucher.id().toString());
        });
        if (!decorated) {
            throw new IOException("Could not attach identification to the voucher item.");
        }
        if (remote == null) {
            store.save(voucher);
            return CompletableFuture.completedFuture(deliver(player, item, tag));
        }
        return remote.issueVoucher(voucher).thenApply(ignored -> deliver(player, item, tag));
    }

    private IssueResult deliver(Player player, ItemStack item, TagDefinition tag) {
        if (!sameSession(player)) {
            return IssueResult.PLAYER_OFFLINE;
        }
        var inventory = player.getInventory();
        int slot = freeSlot(inventory);
        if (slot < 0) {
            return IssueResult.INVENTORY_FULL;
        }
        inventory.setItem(slot, item);
        player.sendMessage(plugin.getLanguageManager().getMessage("voucher.received", Map.of("name", tag.name())));
        return IssueResult.ISSUED;
    }

    private int freeSlot(PlayerInventory inventory) {
        ItemStack[] contents = inventory.getStorageContents();
        for (int slot = 0; slot < contents.length; slot++) {
            if (contents[slot] == null || contents[slot].getType().isAir()) {
                return slot;
            }
        }
        return -1;
    }

    public boolean isVoucher(ItemStack item) {
        return item != null && item.getType() == Material.PAPER && item.getPersistentDataContainer().has(key);
    }

    public void redeem(Player player, ItemStack interactedItem) {
        var inventory = player.getInventory();
        int slot = inventory.getHeldItemSlot();
        if (!player.hasPermission("chadtag.use") || !player.hasPermission("chadtag.voucher.redeem")) {
            send(player, "command.no-permission");
            return;
        }
        UUID id = readId(interactedItem);
        if (id == null) {
            send(player, "voucher.invalid");
            return;
        }
        if (!id.equals(readId(inventory.getItemInMainHand()))) {
            return;
        }
        if (remote != null) {
            redeemRemote(player, id, slot);
            return;
        }
        try {
            TitleVoucher voucher = store.load(id);
            if (voucher == null) {
                send(player, "voucher.invalid");
                return;
            }
            PlayerTagManager players = plugin.getPlayerTagManager();
            if (voucher.redeemed()) {
                send(player, "voucher.spent");
                return;
            }
            if (voucher.reservedBy() != null && players.hasVoucherReceipt(voucher.reservedBy(), id)) {
                complete(voucher);
                send(player, "voucher.spent");
                return;
            }
            TagDefinition tag = plugin.getTagManager().find(voucher.tagId());
            if (tag == null || !tag.enabled()) {
                send(player, "voucher.unavailable");
                return;
            }
            if (players.getData(player).grants().contains(tag.id())) {
                send(player, "voucher.already-permanent");
                return;
            }

            // Reserve the serial first. The grant and receipt then use a single profile write.
            TitleVoucher reserved = voucher.reserve(player.getUniqueId());
            store.save(reserved);
            long expiresAt = players.redeemVoucher(player, reserved);
            complete(reserved);
            consume(inventory, slot, id);
            sendReward(player, tag.id(), expiresAt);
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not redeem ChadTag voucher " + id, exception);
            send(player, "voucher.storage-error");
        } catch (IllegalArgumentException exception) {
            send(player, "command.duration-invalid");
        }
    }

    private void redeemRemote(Player player, UUID id, int slot) {
        UUID playerId = player.getUniqueId();
        if (!pendingRedemptions.add(playerId)) {
            send(player, "voucher.pending");
            return;
        }
        Set<String> enabledTags = plugin.getTagManager().all().stream().filter(TagDefinition::enabled)
                .map(TagDefinition::id).collect(Collectors.toUnmodifiableSet());
        remote.redeemVoucher(id, playerId, player.getName(), enabledTags).whenComplete((result, error) -> {
            pendingRedemptions.remove(playerId);
            if (!sameSession(player)) {
                return;
            }
            if (error != null) {
                Throwable failure = error instanceof CompletionException ? error.getCause() : error;
                send(player, failure instanceof IllegalArgumentException ? "command.duration-invalid" : "voucher.storage-error");
                return;
            }
            switch (result.status()) {
                case INVALID -> send(player, "voucher.invalid");
                case SPENT -> send(player, "voucher.spent");
                case UNAVAILABLE -> send(player, "voucher.unavailable");
                case ALREADY_PERMANENT -> send(player, "voucher.already-permanent");
                case REDEEMED -> {
                    PlayerInventory inventory = player.getInventory();
                    if (!consume(inventory, slot, id)) {
                        // The player can move the item while the database is processing the redemption.
                        for (int index = 0; index < inventory.getSize(); index++) {
                            if (consume(inventory, index, id)) {
                                break;
                            }
                        }
                    }
                    plugin.getPlayerTagManager().applyVoucherProfile(player, result.profile());
                    sendReward(player, result.tagId(), result.expiresAt());
                }
            }
        });
    }

    private boolean sameSession(Player player) {
        return player.isOnline() && plugin.getServer().getPlayer(player.getUniqueId()) == player;
    }

    private boolean consume(PlayerInventory inventory, int slot, UUID id) {
        ItemStack held = inventory.getItem(slot);
        if (!id.equals(readId(held))) {
            return false;
        }
        if (held.getAmount() == 1) {
            inventory.setItem(slot, null);
        } else {
            ItemStack rest = held.clone();
            rest.setAmount(held.getAmount() - 1);
            inventory.setItem(slot, rest);
        }
        return true;
    }

    private void sendReward(Player player, String tagId, long expiresAt) {
        var language = plugin.getLanguageManager();
        TagDefinition tag = plugin.getTagManager().find(tagId);
        String name = tag == null ? tagId : tag.name();
        player.sendMessage(expiresAt == 0
                ? language.getMessage("voucher.redeemed-permanent", Map.of("name", name))
                : language.getMessage("voucher.redeemed-timed", Map.of("name", name, "time", TimedTagText.expiresAt(expiresAt))));
    }

    public enum IssueResult {
        ISSUED, INVENTORY_FULL, PLAYER_OFFLINE
    }

    private void complete(TitleVoucher voucher) {
        try {
            store.save(voucher.complete());
        } catch (IOException exception) {
            // A later attempt can still prove redemption from the persisted receipt.
            plugin.getLogger().log(Level.WARNING, "Voucher " + voucher.id() + " has a receipt but could not be marked redeemed.", exception);
        }
    }

    private UUID readId(ItemStack item) {
        if (item == null || item.getType() != Material.PAPER
                || !item.getPersistentDataContainer().has(key, PersistentDataType.STRING)) {
            return null;
        }
        String value = item.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        try {
            return value == null ? null : UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private void send(Player player, String key) {
        player.sendMessage(plugin.getLanguageManager().getMessage(key));
    }
}
