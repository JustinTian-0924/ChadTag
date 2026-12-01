package basementhost.randomchad.storage;

import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.StorageSettings;

import java.io.IOException;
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
import java.util.UUID;

// One background worker owns this store and its connection.
public final class MariaDbPlayerStore implements AutoCloseable {
    private static final int BATCH_SIZE = 128;
    private final StorageSettings.MariaDb settings;
    private final Driver driver;
    private Connection connection;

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
        } catch (SQLException exception) {
            try {
                opened.close();
            } catch (SQLException closeFailure) {
                exception.addSuppressed(closeFailure);
            }
            throw exception;
        }
        connection = opened;
    }

    public Profile load(UUID id) throws SQLException, IOException {
        try (var statement = connection.prepareStatement("""
                SELECT revision, payload FROM chadtag_player_profiles WHERE player_id = ?
                """)) {
            statement.setString(1, id.toString());
            try (var rows = statement.executeQuery()) {
                return rows.next() ? read(id, rows) : Profile.empty(id);
            }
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
        if (connection != null) {
            Connection old = connection;
            connection = null;
            old.close();
        }
    }

    public record Profile(long revision, PlayerTagData data) {
        private static Profile empty(UUID id) {
            return new Profile(0, PlayerTagData.empty(id));
        }
    }
}
