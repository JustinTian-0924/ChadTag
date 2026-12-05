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
import basementhost.randomchad.storage.MariaDbPlayerStore.Profile;
import basementhost.randomchad.util.TimedGrantMath;
import basementhost.randomchad.util.TimedTagText;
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
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.function.BiConsumer;

// Access this manager on the server thread; permission checks use the current Bukkit permissions.
public final class PlayerTagManager {
    public static final String CUSTOM_NAME_COLOR_PERMISSION = "chadtag.namecolor.custom";
    public static final String ALL_CHAT_COLORS_PERMISSION = "chadtag.chatcolor.all";
    private final TagManager tags;
    private final RecordStore<PlayerTagData> store;
    private final MariaDbProfiles remote;
    private final Logger logger;
    private final Map<UUID, PlayerTagData> cache = new HashMap<>();
    private final Set<UUID> dirty = new HashSet<>();
    private final Map<UUID, RemoteSession> sessions = new HashMap<>();
    private final Map<UUID, CompletableFuture<?>> pendingChanges = new HashMap<>();
    private final Map<UUID, Integer> queuedChanges = new HashMap<>();
    private boolean polling;
    private BiConsumer<Player, Boolean> selectionListener = (player, attributesChanged) -> { };
    private NameColorSettings nameColors = NameColorSettings.defaults();
    private ChatColorSettings chatColors = ChatColorSettings.defaults();

    public PlayerTagManager(TagManager tags, RecordStore<PlayerTagData> store, Logger logger) {
        this.tags = tags;
        this.store = store;
        this.remote = null;
        this.logger = logger;
    }

    public PlayerTagManager(TagManager tags, MariaDbProfiles remote, Logger logger) {
        this.tags = tags;
        this.store = null;
        this.remote = remote;
        this.logger = logger;
    }

    public PlayerTagData getData(OfflinePlayer player) throws IOException {
        PlayerTagData data = cache.get(player.getUniqueId());
        if (remote != null) {
            if (data == null) {
                throw new IOException("The shared player profile has not been loaded yet.");
            }
            return data;
        }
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

    public boolean usesMariaDb() {
        return remote != null;
    }

    public CompletableFuture<UUID> findSharedPlayer(String name) {
        return remote.findByName(name);
    }

    public CompletableFuture<PlayerTagData> statusData(OfflinePlayer player) throws IOException {
        Player online = player.getPlayer();
        if (online != null) {
            return CompletableFuture.completedFuture(reconcile(online));
        }
        if (remote == null) {
            return CompletableFuture.completedFuture(getData(player));
        }
        return remote.load(player.getUniqueId()).thenApply(profile -> profile.data().expireOffline(System.currentTimeMillis()));
    }

    public void loadRemote(Player player) {
        UUID id = player.getUniqueId();
        RemoteSession session = new RemoteSession(player);
        sessions.put(id, session);
        cache.remove(id);
        remote.load(id).whenComplete((profile, error) -> {
            if (error == null && sessions.get(id) == session) {
                acceptRemote(session, profile, false);
                rememberRemoteName(session);
            }
        });
    }

    public void refreshRemote() {
        if (polling || sessions.isEmpty()) {
            return;
        }
        Map<UUID, RemoteSession> requested = Map.copyOf(sessions);
        Map<UUID, Long> known = new HashMap<>();
        requested.forEach((id, session) -> known.put(id, session.profile == null ? -1L : session.profile.revision()));
        polling = true;
        remote.loadChanged(known).whenComplete((found, error) -> {
            polling = false;
            if (error == null) {
                found.forEach((id, profile) -> acceptRemote(requested.get(id), profile, false));
                requested.forEach((id, session) -> {
                    if (sessions.get(id) == session && session.profile != null) {
                        rememberRemoteName(session);
                    }
                });
            }
        });
    }

    private void acceptRemote(RemoteSession session, Profile profile, boolean forceAttributes) {
        if (session == null || sessions.get(session.player.getUniqueId()) != session
                || (session.profile != null && session.profile.revision() > profile.revision())) {
            return;
        }
        session.profile = profile;
        Player player = session.player;
        PlayerTagData effective = remoteView(player, profile.data());
        publish(effective, forceAttributes, player);
    }

    public void applyVoucherProfile(Player player, Profile profile) {
        RemoteSession session = sessions.get(player.getUniqueId());
        if (session != null && session.player == player) {
            acceptRemote(session, profile, false);
        }
    }

    private PlayerTagData remoteView(Player player, PlayerTagData raw) {
        long now = System.currentTimeMillis();
        return sanitized(player, raw.expireOffline(now), now);
    }

    private void rememberRemoteName(RemoteSession session) {
        if (session.savingName || Objects.equals(session.profile.data().lastName(), session.player.getName())) {
            return;
        }
        session.savingName = true;
        changeRemote(session.player, false, data -> new Change<>(data, null))
                .whenComplete((value, error) -> session.savingName = false);
    }

    private static final class RemoteSession {
        private final Player player;
        private Profile profile;
        private boolean savingName;
        private boolean savingReminder;

        private RemoteSession(Player player) {
            this.player = player;
        }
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

    public CompletableFuture<Void> setChatColor(Player player, ChatColorSelection selection) {
        return change(player, false, raw -> {
            requireLive(player);
            if (!canUseChatColor(player, selection)) {
                throw new IllegalArgumentException("chat-color-locked");
            }
            PlayerTagData current = remote == null ? sanitized(player, raw) : raw;
            return new Change<>(current.withChatColor(selection), null);
        });
    }

    public CompletableFuture<Void> setNameColor(Player player, NameColorSelection selection) {
        return change(player, false, raw -> {
            requireLive(player);
            if (selection.mode() == NameColorMode.CUSTOM) {
                if (!player.hasPermission(CUSTOM_NAME_COLOR_PERMISSION)) {
                    throw new IllegalArgumentException("name-color-locked");
                }
                if (!nameColors.palette().containsKey(selection.colorId())) {
                    throw new IllegalArgumentException("name-color-unavailable");
                }
            }
            PlayerTagData current = remote == null ? sanitized(player, raw) : raw;
            return new Change<>(current.withNameColor(selection), null);
        });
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

    public CompletableFuture<Boolean> grant(OfflinePlayer player, TagDefinition tag) {
        return change(player, false, current -> current.grants().contains(tag.id())
                ? new Change<>(current, false)
                : new Change<>(prepareGrant(player, current, System.currentTimeMillis()).withGrant(tag.id(), true), true));
    }

    public CompletableFuture<Long> grantTemporary(OfflinePlayer player, TagDefinition tag, long duration, boolean reset) {
        return change(player, false, current -> {
            long now = System.currentTimeMillis();
            long expiresAt = TimedGrantMath.deadline(current.temporaryGrants().get(tag.id()), now, duration, reset);
            return new Change<>(prepareGrant(player, current, now).withTemporaryGrant(tag.id(), expiresAt), expiresAt);
        });
    }

    private PlayerTagData prepareGrant(OfflinePlayer player, PlayerTagData current, long now) {
        // Retire expired title selections before granting a new source.
        Player online = player.getPlayer();
        return remote == null && online != null ? sanitized(online, current, now) : current.expireOffline(now);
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

    public CompletableFuture<Boolean> revokeTemporary(OfflinePlayer player, String id) {
        return change(player, false, current -> {
            if (!current.temporaryGrants().containsKey(id)) {
                return new Change<>(current, false);
            }
            PlayerTagData updated = current.withoutTemporaryGrant(id);
            Player online = player.getPlayer();
            if (remote == null && online != null) {
                updated = sanitized(online, updated);
            } else if (!updated.grants().contains(id)) {
                updated = updated.recheckSelection(id);
            }
            return new Change<>(updated, true);
        });
    }

    public CompletableFuture<Boolean> revoke(OfflinePlayer player, String id) {
        return change(player, false, current -> {
            if (!current.grants().contains(id)) {
                return new Change<>(current, false);
            }
            PlayerTagData updated = current.withGrant(id, false);
            Player online = player.getPlayer();
            if (remote == null && online != null) {
                updated = sanitized(online, updated);
            } else if (!TimedGrantMath.active(updated.temporaryGrants().get(id), System.currentTimeMillis())) {
                updated = updated.recheckSelection(id);
            }
            return new Change<>(updated, true);
        });
    }

    public CompletableFuture<Void> equip(Player player, TagDefinition tag, SelectionMode mode) {
        return change(player, mode.includesAttributes(), raw -> {
            requireLive(player);
            long now = System.currentTimeMillis();
            if (!isUnlocked(player, tag, raw, now)) {
                throw new IllegalArgumentException("locked");
            }
            if (mode.includesAttributes() && !tag.hasAttributes()) {
                throw new IllegalArgumentException("no-attributes");
            }
            PlayerTagData updated = remote == null ? sanitized(player, raw, now) : raw.expireOffline(now);
            if (remote != null && updated.selectionRechecks().contains(tag.id())) {
                if (!hasTagPermission(player, tag)) {
                    Map<SelectionSlot, String> selections = new EnumMap<>(SelectionSlot.class);
                    selections.putAll(updated.selections());
                    selections.values().removeIf(tag.id()::equals);
                    updated = updated.withSelections(selections);
                }
                Set<String> rechecks = new HashSet<>(updated.selectionRechecks());
                rechecks.remove(tag.id());
                updated = updated.withSelectionRechecks(rechecks);
            }
            return new Change<>(updated.withSelection(tag.position(), mode, tag.id()), null);
        });
    }

    public CompletableFuture<Void> clear(Player player, TagPosition position, SelectionMode mode) {
        return change(player, false, raw -> {
            requireLive(player);
            PlayerTagData current = remote == null ? sanitized(player, raw) : raw;
            return new Change<>(current.withSelection(position, mode, null), null);
        });
    }

    private void requireLive(Player player) {
        if (remote != null && (!player.isOnline() || Bukkit.getPlayer(player.getUniqueId()) != player)) {
            throw new IllegalArgumentException("profile-session-ended");
        }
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
        if (remote != null) {
            RemoteSession session = sessions.get(player.getUniqueId());
            if (session != null && session.profile != null) {
                acceptRemote(session, session.profile, false);
            }
            return cache.get(player.getUniqueId());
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
        List<Reminder> due = dueReminders(player, data, reminders, now);
        if (due.isEmpty()) {
            return;
        }
        if (remote != null) {
            RemoteSession session = sessions.get(player.getUniqueId());
            if (session == null || session.savingReminder) {
                return;
            }
            session.savingReminder = true;
            changeRemote(player, false, raw -> {
                if (sessions.get(player.getUniqueId()) != session) {
                    return new Change<>(raw, List.<Reminder>of());
                }
                List<Reminder> confirmed = dueReminders(player, remoteView(player, raw), reminders, System.currentTimeMillis());
                return new Change<>(recordReminders(raw, confirmed), confirmed);
            }).whenComplete((confirmed, error) -> {
                session.savingReminder = false;
                if (error == null && sessions.get(player.getUniqueId()) == session) {
                    sendReminders(player, language, confirmed, System.currentTimeMillis());
                }
            });
            return;
        }
        PlayerTagData updated = recordReminders(data, due);
        // Use the normal save cycle without notifying attribute or display listeners.
        cache.put(updated.playerId(), updated);
        dirty.add(updated.playerId());
        sendReminders(player, language, due, now);
    }

    private List<Reminder> dueReminders(Player player, PlayerTagData data, ExpiryReminderSettings reminders, long now) {
        List<Reminder> due = new ArrayList<>();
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
            due.add(new Reminder(tag, grant.getValue(), threshold));
        }
        return due;
    }

    private PlayerTagData recordReminders(PlayerTagData data, List<Reminder> reminders) {
        for (Reminder reminder : reminders) {
            data = data.withExpiryReminder(reminder.tag().id(), reminder.threshold());
        }
        return data;
    }

    private void sendReminders(Player player, LanguageManager language, List<Reminder> reminders, long now) {
        for (Reminder reminder : reminders) {
            if (reminder.deadline() > now) {
                player.sendMessage(TimedTagText.reminder(language, reminder.tag().name(), reminder.deadline(), now));
            }
        }
    }

    private record Reminder(TagDefinition tag, long deadline, long threshold) {
    }

    public void unload(Player player) {
        if (remote != null) {
            sessions.remove(player.getUniqueId());
            cache.remove(player.getUniqueId());
            return;
        }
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
        if (remote != null) {
            return;
        }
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
        if (remote != null) {
            remote.close();
            return;
        }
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
        dirty.remove(data.playerId());
        publish(data, forceAttributes, Bukkit.getPlayer(data.playerId()));
    }

    private void publish(PlayerTagData data, boolean forceAttributes, Player online) {
        PlayerTagData previous = cache.put(data.playerId(), data);
        if (online != null && (forceAttributes || previous == null || !previous.selections().equals(data.selections())
                || !previous.grants().equals(data.grants()) || !previous.nameColor().equals(data.nameColor())
                || !previous.chatColor().equals(data.chatColor())
                || !previous.temporaryGrants().equals(data.temporaryGrants()))) {
            selectionListener.accept(online, forceAttributes || !data.sameAttributeSelections(previous));
        }
    }

    private <T> CompletableFuture<T> change(OfflinePlayer player, boolean forceAttributes,
                                            Function<PlayerTagData, Change<T>> operation) {
        if (remote != null) {
            return changeRemote(player, forceAttributes, operation);
        }
        try {
            PlayerTagData current = getData(player);
            Change<T> change = operation.apply(current);
            if (forceAttributes || !current.equals(change.data())) {
                commit(change.data(), forceAttributes);
            }
            return CompletableFuture.completedFuture(change.result());
        } catch (IOException | RuntimeException exception) {
            return CompletableFuture.failedFuture(exception);
        }
    }

    private <T> CompletableFuture<T> changeRemote(OfflinePlayer player, boolean forceAttributes,
                                                  Function<PlayerTagData, Change<T>> operation) {
        UUID id = player.getUniqueId();
        int queued = queuedChanges.getOrDefault(id, 0);
        if (queued >= 8) {
            return CompletableFuture.failedFuture(new IOException("Too many pending changes to this shared profile."));
        }
        queuedChanges.put(id, queued + 1);
        RemoteSession session = sessions.get(id);
        CompletableFuture<?> previous = pendingChanges.getOrDefault(id, CompletableFuture.completedFuture(null));
        CompletableFuture<T> request = previous.handle((value, error) -> null)
                .thenCompose(ignored -> tryChange(player, session, forceAttributes, operation, 3));
        pendingChanges.put(id, request);
        request.whenComplete((value, error) -> {
            pendingChanges.remove(id, request);
            queuedChanges.computeIfPresent(id, (key, count) -> count == 1 ? null : count - 1);
        });
        return request;
    }

    private <T> CompletableFuture<T> tryChange(OfflinePlayer player, RemoteSession session, boolean forceAttributes,
                                               Function<PlayerTagData, Change<T>> operation, int retries) {
        return remote.load(player.getUniqueId()).thenCompose(current -> {
            PlayerTagData data = current.data();
            Player online = Bukkit.getPlayer(player.getUniqueId());
            if (online != null && online.getName() != null) {
                data = data.withName(online.getName());
            }
            Change<T> change = operation.apply(data);
            if (current.data().equals(change.data())) {
                acceptRemote(session, current, forceAttributes);
                return CompletableFuture.completedFuture(change.result());
            }
            return remote.save(current.revision(), change.data()).thenCompose(saved -> {
                if (saved) {
                    acceptRemote(session, new Profile(current.revision() + 1, change.data()), forceAttributes);
                    return CompletableFuture.completedFuture(change.result());
                }
                if (retries > 0) {
                    return tryChange(player, session, forceAttributes, operation, retries - 1);
                }
                return CompletableFuture.failedFuture(new IOException("The shared profile changed repeatedly. Try again."));
            });
        });
    }

    private record Change<T>(PlayerTagData data, T result) {
    }

    private void logFailure(UUID playerId, IOException exception) {
        logger.log(Level.SEVERE, "Could not save/read ChadTag data for " + playerId + ". Data retained for retry.", exception);
    }
}
