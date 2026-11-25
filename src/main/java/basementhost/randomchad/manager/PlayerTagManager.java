package basementhost.randomchad.manager;

import basementhost.randomchad.lang.LanguageManager;
import basementhost.randomchad.model.ExpiryReminderSettings;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionMode;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.model.TagPosition;
import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.model.NameColorMode;
import basementhost.randomchad.model.NameColorSelection;
import basementhost.randomchad.model.NameColorSettings;
import basementhost.randomchad.model.ChatColorMode;
import basementhost.randomchad.model.ChatColorOption;
import basementhost.randomchad.model.ChatColorSelection;
import basementhost.randomchad.model.ChatColorSettings;
import basementhost.randomchad.storage.RecordStore;
import basementhost.randomchad.util.TimedGrantMath;
import basementhost.randomchad.util.TimedTagText;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.function.BiConsumer;

// Access this manager on the server thread; permission checks use the current Bukkit permissions.
public final class PlayerTagManager {
    public static final String CUSTOM_NAME_COLOR_PERMISSION = "chadtag.namecolor.custom";
    public static final String ALL_CHAT_COLORS_PERMISSION = "chadtag.chatcolor.all";
    private final TagManager tags;
    private final RecordStore<PlayerTagData> store;
    private final Logger logger;
    private final Map<UUID, PlayerTagData> cache = new HashMap<>();
    private final Set<UUID> dirty = new HashSet<>();
    private BiConsumer<Player, Boolean> selectionListener = (player, attributesChanged) -> { };
    private NameColorSettings nameColors = NameColorSettings.defaults();
    private ChatColorSettings chatColors = ChatColorSettings.defaults();

    public PlayerTagManager(TagManager tags, RecordStore<PlayerTagData> store, Logger logger) {
        this.tags = tags;
        this.store = store;
        this.logger = logger;
    }

    public PlayerTagData getData(OfflinePlayer player) throws IOException {
        PlayerTagData data = cache.get(player.getUniqueId());
        if (data == null) {
            data = store.load(player.getUniqueId());
            cache.put(player.getUniqueId(), data);
        }
        if (player.getName() != null && !player.getName().equals(data.lastName())) {
            data = data.withName(player.getName());
            cache.put(data.playerId(), data);
            dirty.add(data.playerId());
        }
        if (!player.isOnline()) {
            PlayerTagData updated = data.expireOffline(System.currentTimeMillis());
            if (!updated.equals(data)) {
                data = updated;
                cache.put(data.playerId(), data);
                dirty.add(data.playerId());
            }
        }
        return data;
    }

    public void setSelectionListener(BiConsumer<Player, Boolean> listener) {
        selectionListener = listener;
    }

    public void configureNameColors(NameColorSettings settings) {
        nameColors = settings;
    }

    public void configureChatColors(ChatColorSettings settings) {
        chatColors = settings;
    }

    public boolean canUseChatColor(Player player, ChatColorSelection selection) {
        if (selection.mode() == ChatColorMode.DEFAULT) {
            return true;
        }
        if (selection.mode() == ChatColorMode.CUSTOM) {
            ChatColorOption option = chatColors.palette().get(selection.colorId());
            return option != null && (player.hasPermission(ALL_CHAT_COLORS_PERMISSION)
                    || option.permission().isEmpty() || player.hasPermission(option.permission()));
        }
        return player.hasPermission(ALL_CHAT_COLORS_PERMISSION)
                || player.hasPermission("chadtag.chatcolor.follow." + selection.mode().key());
    }

    public void setChatColor(Player player, ChatColorSelection selection) throws IOException {
        if (!canUseChatColor(player, selection)) {
            throw new IllegalArgumentException("chat-color-locked");
        }
        commit(sanitized(player, getData(player)).withChatColor(selection));
    }

    public void setNameColor(Player player, NameColorSelection selection) throws IOException {
        if (selection.mode() == NameColorMode.CUSTOM) {
            if (!player.hasPermission(CUSTOM_NAME_COLOR_PERMISSION)) {
                throw new IllegalArgumentException("name-color-locked");
            }
            if (!nameColors.palette().containsKey(selection.colorId())) {
                throw new IllegalArgumentException("name-color-unavailable");
            }
        }
        commit(sanitized(player, getData(player)).withNameColor(selection));
    }

    public PlayerTagData getCachedData(UUID playerId) {
        return cache.get(playerId);
    }

    public boolean isUnlocked(Player player, TagDefinition tag, PlayerTagData data) {
        return isUnlocked(player, tag, data, System.currentTimeMillis());
    }

    private boolean isUnlocked(Player player, TagDefinition tag, PlayerTagData data, long now) {
        return tag.enabled() && (data.grants().contains(tag.id())
                || TimedGrantMath.active(data.temporaryGrants().get(tag.id()), now)
                || hasTagPermission(player, tag));
    }

    public String unlockSource(Player player, TagDefinition tag, PlayerTagData data) {
        if (!tag.enabled()) {
            return "disabled";
        }
        boolean grant = data.grants().contains(tag.id());
        boolean permission = hasTagPermission(player, tag);
        boolean temporary = TimedGrantMath.active(data.temporaryGrants().get(tag.id()), System.currentTimeMillis());
        if (temporary) {
            return grant || permission ? "multiple" : "temporary";
        }
        if (grant && permission) {
            return "both";
        }
        return grant ? "grant" : permission ? "permission" : "locked";
    }

    private boolean hasTagPermission(Player player, TagDefinition tag) {
        return !tag.permission().isEmpty() && player.hasPermission(tag.permission());
    }

    public boolean grant(OfflinePlayer player, TagDefinition tag) throws IOException {
        PlayerTagData current = getData(player);
        if (current.grants().contains(tag.id())) {
            return false;
        }
        commit(prepareGrant(player, current, System.currentTimeMillis()).withGrant(tag.id(), true));
        return true;
    }

    public long grantTemporary(OfflinePlayer player, TagDefinition tag, long duration, boolean reset) throws IOException {
        PlayerTagData current = getData(player);
        long now = System.currentTimeMillis();
        long expiresAt = TimedGrantMath.deadline(current.temporaryGrants().get(tag.id()), now, duration, reset);
        commit(prepareGrant(player, current, now).withTemporaryGrant(tag.id(), expiresAt));
        return expiresAt;
    }

    private PlayerTagData prepareGrant(OfflinePlayer player, PlayerTagData current, long now) {
        // Retire expired title selections before granting a new source.
        Player online = player.getPlayer();
        return online != null ? sanitized(online, current, now) : current.expireOffline(now);
    }

    public boolean hasVoucherReceipt(UUID playerId, UUID voucherId) throws IOException {
        PlayerTagData data = cache.get(playerId);
        return (data == null ? store.load(playerId) : data).voucherReceipts().contains(voucherId);
    }

    public long redeemVoucher(Player player, TitleVoucher voucher) throws IOException {
        PlayerTagData current = getData(player);
        String tagId = voucher.tagId();
        long now = System.currentTimeMillis();
        PlayerTagData prepared = prepareGrant(player, current, now);
        if (voucher.durationMillis() == 0) {
            commit(prepared.withGrant(tagId, true).withVoucherReceipt(voucher.id()));
            return 0;
        }
        long expiresAt = TimedGrantMath.deadline(current.temporaryGrants().get(tagId), now, voucher.durationMillis(), false);
        commit(prepared.withTemporaryGrant(tagId, expiresAt).withVoucherReceipt(voucher.id()));
        return expiresAt;
    }

    public boolean revokeTemporary(OfflinePlayer player, String id) throws IOException {
        PlayerTagData current = getData(player);
        if (!current.temporaryGrants().containsKey(id)) {
            return false;
        }
        PlayerTagData updated = current.withoutTemporaryGrant(id);
        if (player.getPlayer() != null) {
            updated = sanitized(player.getPlayer(), updated);
        } else if (!updated.grants().contains(id)) {
            updated = updated.recheckSelection(id);
        }
        commit(updated);
        return true;
    }

    public boolean revoke(OfflinePlayer player, String id) throws IOException {
        PlayerTagData current = getData(player);
        if (!current.grants().contains(id)) {
            return false;
        }
        PlayerTagData updated = current.withGrant(id, false);
        if (player.getPlayer() != null) {
            updated = sanitized(player.getPlayer(), updated);
        } else if (!TimedGrantMath.active(updated.temporaryGrants().get(id), System.currentTimeMillis())) {
            updated = updated.recheckSelection(id);
        }
        // Offline permission-based selections are rechecked when the player joins.
        commit(updated);
        return true;
    }

    public void equip(Player player, TagDefinition tag, SelectionMode mode) throws IOException {
        PlayerTagData current = getData(player);
        long now = System.currentTimeMillis();
        if (!isUnlocked(player, tag, current, now)) {
            throw new IllegalArgumentException("locked");
        }
        if (mode.includesAttributes() && !tag.hasAttributes()) {
            throw new IllegalArgumentException("no-attributes");
        }
        commit(sanitized(player, current, now).withSelection(tag.position(), mode, tag.id()), mode.includesAttributes());
    }

    public void clear(Player player, TagPosition position, SelectionMode mode) throws IOException {
        commit(sanitized(player, getData(player)).withSelection(position, mode, null));
    }

    public PlayerTagData reconcile(Player player) throws IOException {
        getData(player);
        return reconcileCached(player);
    }

    public PlayerTagData reconcileCached(Player player) {
        PlayerTagData current = cache.get(player.getUniqueId());
        if (current == null) {
            return null;
        }
        PlayerTagData updated = sanitized(player, current);
        if (!updated.equals(current)) {
            // Invalid selections stop being effective immediately, even if the disk is temporarily unavailable.
            cache.put(updated.playerId(), updated);
            dirty.add(updated.playerId());
            selectionListener.accept(player, !updated.sameAttributeSelections(current));
        }
        return updated;
    }

    public void reconcileOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!cache.containsKey(player.getUniqueId())) {
                continue;
            }
            try {
                reconcile(player);
            } catch (IOException exception) {
                logFailure(player.getUniqueId(), exception);
            }
        }
    }

    public void checkTemporaryGrants(ExpiryReminderSettings reminders, LanguageManager language) {
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerTagData data = cache.get(player.getUniqueId());
            if (data == null || data.temporaryGrants().isEmpty()) {
                continue;
            }
            if (data.temporaryGrants().values().stream().anyMatch(expiresAt -> expiresAt <= now)) {
                data = reconcileCached(player);
            }
            if (reminders.enabled() && !reminders.thresholds().isEmpty()
                    && (!reminders.equippedOnly() || !data.selections().isEmpty())) {
                sendExpiryReminders(player, data, reminders, language, now);
            }
        }
    }

    private void sendExpiryReminders(Player player, PlayerTagData data, ExpiryReminderSettings reminders,
                                     LanguageManager language, long now) {
        PlayerTagData updated = data;
        List<Component> messages = null;
        for (var grant : data.temporaryGrants().entrySet()) {
            String id = grant.getKey();
            long threshold = reminders.dueThreshold(grant.getValue() - now, data.expiryRemindersSent().getOrDefault(id, 0L));
            if (threshold == 0 || data.grants().contains(id)
                    || (reminders.equippedOnly() && !data.selections().containsValue(id))) {
                continue;
            }
            TagDefinition tag = tags.find(id);
            if (tag == null || !tag.enabled() || hasTagPermission(player, tag)) {
                continue;
            }
            if (messages == null) {
                messages = new ArrayList<>();
            }
            messages.add(TimedTagText.reminder(language, tag.name(), grant.getValue(), now));
            updated = updated.withExpiryReminder(id, threshold);
        }
        if (messages != null) {
            // Use the normal save cycle without notifying attribute or display listeners.
            cache.put(updated.playerId(), updated);
            dirty.add(updated.playerId());
            messages.forEach(player::sendMessage);
        }
    }

    public void unload(Player player) {
        if (!cache.containsKey(player.getUniqueId())) {
            return;
        }
        try {
            store.save(cache.get(player.getUniqueId()));
            dirty.remove(player.getUniqueId());
            cache.remove(player.getUniqueId());
        } catch (IOException exception) {
            // Retain unsaved data in memory so autosave can retry after the player leaves.
            logFailure(player.getUniqueId(), exception);
            dirty.add(player.getUniqueId());
        }
    }

    public void saveDirty() {
        for (UUID playerId : new ArrayList<>(dirty)) {
            try {
                commit(cache.get(playerId));
            } catch (IOException exception) {
                logFailure(playerId, exception);
            }
        }
        cache.keySet().removeIf(id -> Bukkit.getPlayer(id) == null && !dirty.contains(id));
    }

    public void saveAll() {
        dirty.addAll(cache.keySet());
        saveDirty();
    }

    private PlayerTagData sanitized(Player player, PlayerTagData current) {
        return sanitized(player, current, System.currentTimeMillis());
    }

    private PlayerTagData sanitized(Player player, PlayerTagData current, long now) {
        current = current.withoutExpiredTemporaryGrants(now);
        Map<SelectionSlot, String> valid = new EnumMap<>(SelectionSlot.class);
        for (Map.Entry<SelectionSlot, String> entry : current.selections().entrySet()) {
            TagDefinition tag = tags.find(entry.getValue());
            SelectionSlot slot = entry.getKey();
            if (tag != null && tag.position() == slot.position() && isUnlocked(player, tag, current, now)
                    // A new offline grant must not hide a lapse; permission sources are resolved only on join.
                    && (!current.selectionRechecks().contains(tag.id())
                    || hasTagPermission(player, tag))
                    && (!slot.isAttributes() || tag.hasAttributes())) {
                valid.put(slot, tag.id());
            }
        }
        NameColorSelection selection = current.nameColor();
        if (selection.mode() == NameColorMode.CUSTOM && (!player.hasPermission(CUSTOM_NAME_COLOR_PERMISSION)
                || !nameColors.palette().containsKey(selection.colorId()))) {
            // Retain the saved swatch, but do not automatically reactivate custom mode when permission returns.
            selection = selection.followPrefix();
        }
        ChatColorSelection chatColor = current.chatColor();
        if (!canUseChatColor(player, chatColor)) {
            chatColor = chatColor.withMode(ChatColorMode.DEFAULT);
        }
        return current.withSelections(valid).withNameColor(selection).withChatColor(chatColor).withSelectionRechecks(Set.of());
    }

    private void commit(PlayerTagData data) throws IOException {
        commit(data, false);
    }

    private void commit(PlayerTagData data, boolean forceAttributes) throws IOException {
        store.save(data);
        PlayerTagData previous = cache.put(data.playerId(), data);
        dirty.remove(data.playerId());
        Player online = Bukkit.getPlayer(data.playerId());
        if (online != null && (forceAttributes || previous == null || !previous.selections().equals(data.selections())
                || !previous.grants().equals(data.grants()) || !previous.nameColor().equals(data.nameColor())
                || !previous.chatColor().equals(data.chatColor())
                || !previous.temporaryGrants().equals(data.temporaryGrants()))) {
            selectionListener.accept(online, forceAttributes || !data.sameAttributeSelections(previous));
        }
    }

    private void logFailure(UUID playerId, IOException exception) {
        logger.log(Level.SEVERE, "Could not save/read ChadTag data for " + playerId + ". Data retained for retry.", exception);
    }
}
