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
import org.bukkit.persistence.PersistentDataType;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

// All voucher delivery and redemption runs on the server thread.
public final class VoucherManager {
    private final ChadTag plugin;
    private final RecordStore<TitleVoucher> store;
    private final NamespacedKey key;

    public VoucherManager(ChadTag plugin, RecordStore<TitleVoucher> store) {
        this.plugin = plugin;
        this.store = store;
        this.key = new NamespacedKey(plugin, "voucher-id");
    }

    public boolean give(Player player, TagDefinition tag, long durationMillis) throws IOException {
        if (!available()) {
            return false;
        }
        var inventory = player.getInventory();
        ItemStack[] storage = inventory.getStorageContents();
        int slot = 0;
        while (slot < storage.length && storage[slot] != null && !storage[slot].getType().isAir()) {
            slot++;
        }
        if (slot == storage.length) {
            return false;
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
        store.save(voucher);
        inventory.setItem(slot, item);
        player.sendMessage(language.getMessage("voucher.received", Map.of("name", tag.name())));
        return true;
    }

    public boolean isVoucher(ItemStack item) {
        return item != null && item.getType() == Material.PAPER && item.getPersistentDataContainer().has(key);
    }

    public boolean available() {
        return store != null;
    }

    public void redeem(Player player, ItemStack interactedItem) {
        var inventory = player.getInventory();
        int slot = inventory.getHeldItemSlot();
        if (!player.hasPermission("chadtag.use") || !player.hasPermission("chadtag.voucher.redeem")) {
            send(player, "command.no-permission");
            return;
        }
        if (!available()) {
            send(player, "voucher.storage-mode-unavailable");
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
            ItemStack held = inventory.getItem(slot);
            if (id.equals(readId(held))) {
                if (held.getAmount() == 1) {
                    inventory.setItem(slot, null);
                } else {
                    ItemStack rest = held.clone();
                    rest.setAmount(held.getAmount() - 1);
                    inventory.setItem(slot, rest);
                }
            }
            var language = plugin.getLanguageManager();
            player.sendMessage(expiresAt == 0
                    ? language.getMessage("voucher.redeemed-permanent", Map.of("name", tag.name()))
                    : language.getMessage("voucher.redeemed-timed", Map.of("name", tag.name(), "time", TimedTagText.expiresAt(expiresAt))));
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Could not redeem ChadTag voucher " + id, exception);
            send(player, "voucher.storage-error");
        } catch (IllegalArgumentException exception) {
            send(player, "command.duration-invalid");
        }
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
