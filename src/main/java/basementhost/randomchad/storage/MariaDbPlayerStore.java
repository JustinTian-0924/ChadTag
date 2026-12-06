package basementhost.randomchad.storage;

import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.StorageSettings;
import basementhost.randomchad.model.TitleVoucher;
import basementhost.randomchad.storage.SqliteStorage.ImportCounts;
import basementhost.randomchad.storage.MariaDbConfigStore.Member;
import basementhost.randomchad.storage.MariaDbConfigStore.Snapshot;
import basementhost.randomchad.storage.MariaDbConfigStore.SyncResult;
import basementhost.randomchad.util.TimedGrantMath;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

// One background worker owns this store and its connection.
public final class MariaDbPlayerStore implements AutoCloseable {
    private static final int BATCH_SIZE = 128;
    private final StorageSettings.MariaDb settings;
    private final Driver driver;
    private volatile Connection connection;
    private MariaDbConfigStore configStore;

    public MariaDbPlayerStore(StorageSettings.MariaDb settings) throws IOException {
        this.settings = settings;
        try {
            driver = Class.forName("org.mariadb.jdbc.Driver").asSubclass(Driver.class).getConstructor().newInstance();
            // The driver registers itself on class initialization. Direct connections need no global registration.
            for (Driver registered : DriverManager.drivers().toList()) {
                if (registered.getClass() == driver.getClass()) {
                    DriverManager.deregisterDriver(registered);
                }
            }
        } catch (ReflectiveOperationException | SQLException | LinkageError exception) {
            throw new IOException("Could not load the bundled MariaDB driver.", exception);
        }
    }

    public void connect() throws SQLException {
        if (connection != null) {
            return;
        }
        Properties options = new Properties();
        options.setProperty("user", settings.username());
        options.setProperty("password", settings.password());
        options.setProperty("connectTimeout", "2000");
        options.setProperty("socketTimeout", "3000");
        Connection opened = driver.connect(settings.jdbcUrl(), options);
        if (opened == null) {
            throw new SQLException("The configured JDBC URL was not accepted by the MariaDB driver.");
        }
        connection = opened;
        try (var statement = opened.createStatement()) {
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chadtag_player_profiles (
                        player_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
                        name_key VARCHAR(64) COLLATE utf8mb4_bin,
                        revision BIGINT NOT NULL,
                        payload LONGTEXT NOT NULL,
                        INDEX chadtag_profile_name (name_key)
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chadtag_vouchers (
                        voucher_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
                        payload LONGTEXT NOT NULL
                    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS chadtag_storage_meta (
                        entry_key VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY
                    ) ENGINE=InnoDB
                    """);
        } catch (SQLException exception) {
            try {
                close();
            } catch (SQLException closeFailure) {
                exception.addSuppressed(closeFailure);
            }
            throw exception;
        }
    }

    public Profile load(UUID id) throws SQLException, IOException {
        return load(id, false);
    }

    public SyncResult synchronizeTags(Member member, long knownRevision, String candidate, boolean publish)
            throws SQLException, IOException {
        MariaDbConfigStore store = configStore();
        return transaction(() -> store.synchronize(member, knownRevision, candidate, publish));
    }

    public Snapshot loadTagRevision(String group, long revision) throws SQLException {
        return configStore().readRevision(group, revision);
    }

    public void leaveConfigGroup(Member member) throws SQLException, IOException {
        MariaDbConfigStore store = configStore;
        if (store != null) {
            transaction(() -> {
                store.leave(member);
                return null;
            });
        }
    }

    private MariaDbConfigStore configStore() throws SQLException {
        if (configStore == null) {
            MariaDbConfigStore prepared = new MariaDbConfigStore(connection);
            prepared.createTables();
            configStore = prepared;
        }
        return configStore;
    }

    private Profile load(UUID id, boolean forUpdate) throws SQLException, IOException {
        try (var statement = connection.prepareStatement("""
                SELECT revision, payload FROM chadtag_player_profiles WHERE player_id = ?
                """ + (forUpdate ? " FOR UPDATE" : ""))) {
            statement.setString(1, id.toString());
            try (var rows = statement.executeQuery()) {
                return rows.next() ? read(id, rows) : Profile.empty(id);
            }
        }
    }

    public void issueVoucher(TitleVoucher voucher) throws SQLException, IOException {
        if (!insertVoucher(voucher)) {
            throw new IOException("The voucher ID already exists in MariaDB.");
        }
    }

    public VoucherRedemption redeemVoucher(UUID id, UUID playerId, String playerName, Set<String> enabledTags)
            throws SQLException, IOException {
        return transaction(() -> {
            // Every redeemer of the same serial locks this row before reading or changing a profile.
            TitleVoucher voucher = lockVoucher(id);
            if (voucher == null) {
                return VoucherRedemption.rejected(VoucherStatus.INVALID);
            }
            if (voucher.redeemed()) {
                return VoucherRedemption.rejected(VoucherStatus.SPENT);
            }
            if (voucher.reservedBy() != null && load(voucher.reservedBy()).data().voucherReceipts().contains(id)) {
                // A SQLite voucher can have a saved receipt from before its final update.
                markVoucherSpent(voucher.complete());
                return VoucherRedemption.rejected(VoucherStatus.SPENT);
            }
            if (!enabledTags.contains(voucher.tagId())) {
                return VoucherRedemption.rejected(VoucherStatus.UNAVAILABLE);
            }
            Profile current = lockOrCreateProfile(playerId);
            if (current.data().voucherReceipts().contains(id)) {
                markVoucherSpent(voucher.reserve(playerId).complete());
                return VoucherRedemption.rejected(VoucherStatus.SPENT);
            }
            String tag = voucher.tagId();
            if (current.data().grants().contains(tag)) {
                return VoucherRedemption.rejected(VoucherStatus.ALREADY_PERMANENT);
            }
            long now = System.currentTimeMillis();
            long expiry = voucher.durationMillis() == 0 ? 0
                    : TimedGrantMath.deadline(current.data().temporaryGrants().get(tag), now, voucher.durationMillis(), false);
            PlayerTagData updated = current.data().expireOffline(now).withName(playerName);
            updated = expiry == 0 ? updated.withGrant(tag, true) : updated.withTemporaryGrant(tag, expiry);
            updated = updated.withVoucherReceipt(id);
            if (!save(current.revision(), updated)) {
                throw new SQLException("Could not update the locked ChadTag profile.");
            }
            markVoucherSpent(voucher.reserve(playerId).complete());
            return new VoucherRedemption(VoucherStatus.REDEEMED, tag, expiry, new Profile(current.revision() + 1, updated));
        });
    }

    private Profile lockOrCreateProfile(UUID id) throws SQLException, IOException {
        try (var statement = connection.prepareStatement("""
                INSERT INTO chadtag_player_profiles (player_id, name_key, revision, payload) VALUES (?, NULL, 1, ?)
                ON DUPLICATE KEY UPDATE player_id = VALUES(player_id)
                """)) {
            statement.setString(1, id.toString());
            statement.setString(2, PlayerDataStore.encode(PlayerTagData.empty(id)));
            statement.executeUpdate();
        }
        return load(id, true);
    }

    private TitleVoucher lockVoucher(UUID id) throws SQLException, IOException {
        try (var statement = connection.prepareStatement("""
                SELECT payload FROM chadtag_vouchers WHERE voucher_id = ? FOR UPDATE
                """)) {
            statement.setString(1, id.toString());
            try (var rows = statement.executeQuery()) {
                return rows.next() ? VoucherStore.read(id, rows.getString(1), "MariaDB/chadtag_vouchers/" + id) : null;
            }
        }
    }

    private boolean insertVoucher(TitleVoucher voucher) throws SQLException {
        try (var statement = connection.prepareStatement("INSERT INTO chadtag_vouchers (voucher_id, payload) VALUES (?, ?)")) {
            statement.setString(1, voucher.id().toString());
            statement.setString(2, VoucherStore.encode(voucher));
            return statement.executeUpdate() == 1;
        } catch (SQLException exception) {
            if (exception.getErrorCode() == 1062) {
                return false;
            }
            throw exception;
        }
    }

    private void markVoucherSpent(TitleVoucher voucher) throws SQLException {
        try (var statement = connection.prepareStatement("UPDATE chadtag_vouchers SET payload = ? WHERE voucher_id = ?")) {
            statement.setString(1, VoucherStore.encode(voucher));
            statement.setString(2, voucher.id().toString());
            if (statement.executeUpdate() != 1) {
                throw new SQLException("Could not mark the locked ChadTag voucher as spent.");
            }
        }
    }

    public ImportCounts importSqlite(Path database) throws SQLException, IOException {
        return importSqlite(database, () -> false);
    }

    public ImportCounts importSqlite(Path database, BooleanSupplier stopping) throws SQLException, IOException {
        return transaction(() -> {
            // The marker claims this target and commits only with both sets of records.
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO chadtag_storage_meta (entry_key) VALUES ('sqlite-import-complete')");
            } catch (SQLException exception) {
                if (exception.getErrorCode() == 1062) {
                    return new ImportCounts(0, 0, true);
                }
                throw exception;
            }
            ImportCounts imported = SqliteStorage.readForImport(database, player -> {
                checkImportRunning(stopping);
                if (!save(0, player)) {
                    throw new IOException("SQLite import conflicts with existing MariaDB player " + player.playerId()
                            + ". Use a separate target database or resolve the conflict before importing.");
                }
            }, voucher -> {
                checkImportRunning(stopping);
                if (!insertVoucher(voucher)) {
                    throw new IOException("SQLite import conflicts with existing MariaDB voucher " + voucher.id()
                            + ". Use a separate target database or resolve the conflict before importing.");
                }
            });
            checkImportRunning(stopping);
            return imported;
        });
    }

    private static void checkImportRunning(BooleanSupplier stopping) throws IOException {
        if (stopping.getAsBoolean()) {
            throw new IOException("SQLite import interrupted by ChadTag shutdown.");
        }
    }

    private <T> T transaction(Transaction<T> operation) throws SQLException, IOException {
        connection.setAutoCommit(false);
        T result;
        try {
            result = operation.run();
            connection.commit();
        } catch (SQLException | IOException | RuntimeException exception) {
            try {
                connection.rollback();
                connection.setAutoCommit(true);
            } catch (SQLException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
                try {
                    close();
                } catch (SQLException closeFailure) {
                    exception.addSuppressed(closeFailure);
                }
            }
            throw exception;
        }
        connection.setAutoCommit(true);
        return result;
    }

    @FunctionalInterface
    private interface Transaction<T> {
        T run() throws SQLException, IOException;
    }

    public enum VoucherStatus {
        REDEEMED, INVALID, SPENT, UNAVAILABLE, ALREADY_PERMANENT
    }

    public record VoucherRedemption(VoucherStatus status, String tagId, long expiresAt, Profile profile) {
        private static VoucherRedemption rejected(VoucherStatus status) {
            return new VoucherRedemption(status, null, 0, null);
        }
    }

    public Map<UUID, Profile> loadChanged(Map<UUID, Long> known) throws SQLException, IOException {
        Map<UUID, Profile> changed = new HashMap<>();
        var entries = new ArrayList<>(known.entrySet());
        for (int start = 0; start < entries.size(); start += BATCH_SIZE) {
            var batch = entries.subList(start, Math.min(start + BATCH_SIZE, entries.size()));
            String conditions = String.join(" OR ", Collections.nCopies(batch.size(), "(player_id = ? AND revision > ?)"));
            try (var statement = connection.prepareStatement(
                    "SELECT player_id, revision, payload FROM chadtag_player_profiles WHERE " + conditions)) {
                int index = 1;
                for (var entry : batch) {
                    statement.setString(index++, entry.getKey().toString());
                    statement.setLong(index++, entry.getValue());
                }
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        UUID id = UUID.fromString(rows.getString("player_id"));
                        changed.put(id, read(id, rows));
                    }
                }
            }
        }
        known.forEach((id, revision) -> {
            if (revision < 0) {
                changed.putIfAbsent(id, Profile.empty(id));
            }
        });
        return changed;
    }

    public UUID findByName(String name) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT player_id FROM chadtag_player_profiles WHERE name_key = ? LIMIT 2
                """)) {
            statement.setString(1, name.toLowerCase(Locale.ROOT));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return null;
                }
                UUID id = UUID.fromString(rows.getString(1));
                return rows.next() ? null : id;
            }
        }
    }

    public boolean save(long expectedRevision, PlayerTagData data) throws SQLException {
        String nameKey = data.lastName() == null ? null : data.lastName().toLowerCase(Locale.ROOT);
        String payload = PlayerDataStore.encode(data);
        if (expectedRevision == 0) {
            try (var statement = connection.prepareStatement("""
                    INSERT INTO chadtag_player_profiles (player_id, name_key, revision, payload) VALUES (?, ?, 1, ?)
                    """)) {
                statement.setString(1, data.playerId().toString());
                statement.setString(2, nameKey);
                statement.setString(3, payload);
                return statement.executeUpdate() == 1;
            } catch (SQLException exception) {
                if (exception.getErrorCode() == 1062) {
                    return false;
                }
                throw exception;
            }
        }
        try (var statement = connection.prepareStatement("""
                UPDATE chadtag_player_profiles SET name_key = ?, payload = ?, revision = revision + 1
                WHERE player_id = ? AND revision = ?
                """)) {
            statement.setString(1, nameKey);
            statement.setString(2, payload);
            statement.setString(3, data.playerId().toString());
            statement.setLong(4, expectedRevision);
            return statement.executeUpdate() == 1;
        }
    }

    private Profile read(UUID id, ResultSet rows) throws SQLException, IOException {
        return new Profile(rows.getLong("revision"), PlayerDataStore.read(id, rows.getString("payload"),
                "MariaDB/chadtag_player_profiles/" + id));
    }

    @Override
    public void close() throws SQLException {
        configStore = null;
        Connection old = connection;
        if (old != null) {
            try {
                old.close();
            } finally {
                connection = null;
            }
        }
    }

    public void abortConnection() throws SQLException {
        Connection active = connection;
        if (active != null) {
            active.abort(Runnable::run);
        }
    }

    public record Profile(long revision, PlayerTagData data) {
        private static Profile empty(UUID id) {
            return new Profile(0, PlayerTagData.empty(id));
        }
    }
}
