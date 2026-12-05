package basementhost.randomchad.storage;

import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.TitleVoucher;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;

public final class SqliteStorage implements Closeable {
    private final Connection connection;
    private final SqliteRecords<PlayerTagData> players;
    private final SqliteRecords<TitleVoucher> vouchers;

    private SqliteStorage(Connection connection) {
        this.connection = connection;
        players = new SqliteRecords<>("player_profiles", PlayerTagData::playerId, PlayerDataStore::encode,
                PlayerDataStore::read, PlayerTagData::empty);
        vouchers = new SqliteRecords<>("vouchers", TitleVoucher::id, VoucherStore::encode,
                VoucherStore::read, id -> null);
    }

    public static SqliteStorage open(Path dataFolder, boolean migrateFromYaml, Logger logger) throws IOException {
        Files.createDirectories(dataFolder);
        Path database = dataFolder.resolve("data.db");
        try {
            SqliteStorage storage = new SqliteStorage(connect(database.toAbsolutePath().toString()));
            try {
                storage.initialize(dataFolder.resolve("data"), migrateFromYaml, logger);
                return storage;
            } catch (IOException | SQLException | RuntimeException | LinkageError exception) {
                try {
                    storage.close();
                } catch (IOException closeFailure) {
                    exception.addSuppressed(closeFailure);
                }
                throw exception;
            }
        } catch (SQLException | LinkageError exception) {
            throw new IOException("Could not open or initialize " + database, exception);
        }
    }

    private static Connection connect(String address) throws SQLException, IOException {
        try {
            // Paper provides the driver.
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException | LinkageError exception) {
            throw new IOException("Could not load the SQLite JDBC driver on this server.", exception);
        }
        return DriverManager.getConnection("jdbc:sqlite:" + address);
    }

    static ImportCounts readForImport(Path database, ImportRecord<PlayerTagData> playerSink,
                                     ImportRecord<TitleVoucher> voucherSink) throws SQLException, IOException {
        if (!Files.isRegularFile(database)) {
            throw new IOException("SQLite import source is missing. Expected plugins/ChadTag/data.db.");
        }
        try (Connection source = connect(database.toAbsolutePath().toUri().toASCIIString() + "?mode=ro")) {
            // Read both tables from the same SQLite snapshot without writing to the source.
            source.setAutoCommit(false);
            SqliteStorage snapshot = new SqliteStorage(source);
            int players = snapshot.players.copyTo(playerSink);
            int vouchers = snapshot.vouchers.copyTo(voucherSink);
            if (players == 0 && vouchers == 0) {
                throw new IOException("SQLite import source has no ChadTag player or voucher records.");
            }
            source.commit();
            return new ImportCounts(players, vouchers, false);
        } catch (LinkageError exception) {
            throw new IOException("Could not open the SQLite source using Paper's SQLite driver.", exception);
        }
    }

    @FunctionalInterface
    interface ImportRecord<T> {
        void accept(T record) throws SQLException, IOException;
    }

    public record ImportCounts(int players, int vouchers, boolean alreadyImported) {
    }

    public RecordStore<PlayerTagData> players() {
        return players;
    }

    public RecordStore<TitleVoucher> vouchers() {
        return vouchers;
    }

    private void initialize(Path legacyData, boolean migrateFromYaml, Logger logger) throws SQLException, IOException {
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout = 1000");
            statement.execute("PRAGMA synchronous = FULL");
        }
        connection.setAutoCommit(false);
        String importSummary = null;
        try {
            players.createTable();
            vouchers.createTable();
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS storage_meta (key TEXT PRIMARY KEY NOT NULL)");
            }
            if (!yamlAlreadyImported()) {
                importSummary = importLegacyData(legacyData, migrateFromYaml);
            }
            connection.commit();
        } catch (SQLException | IOException | RuntimeException | LinkageError exception) {
            try {
                connection.rollback();
            } catch (SQLException rollbackFailure) {
                exception.addSuppressed(rollbackFailure);
            }
            throw exception;
        }
        connection.setAutoCommit(true);
        if (importSummary != null) {
            logger.info(importSummary);
        }
    }

    private boolean yamlAlreadyImported() throws SQLException {
        try (var statement = connection.createStatement();
             var result = statement.executeQuery("SELECT 1 FROM storage_meta WHERE key = 'yaml-import-complete'")) {
            return result.next();
        }
    }

    private String importLegacyData(Path legacyData, boolean migrateFromYaml) throws SQLException, IOException {
        boolean databaseHasData = players.hasRecords() || vouchers.hasRecords();
        if (databaseHasData) {
            if (migrateFromYaml) {
                throw new IOException("Cannot import YAML into data.db because it already has ChadTag records.");
            }
            return null;
        }
        List<Path> playerFiles = yamlFiles(legacyData.resolve("players"));
        List<Path> voucherFiles = yamlFiles(legacyData.resolve("vouchers"));
        boolean hasYaml = !playerFiles.isEmpty() || !voucherFiles.isEmpty();
        if (!migrateFromYaml) {
            if (hasYaml) {
                throw new IOException("ChadTag found YAML saves. Set storage.migrate-from-yaml to true to import them.");
            }
            return null;
        }
        if (!hasYaml) {
            throw new IOException("No ChadTag YAML saves found in data/players or data/vouchers. "
                    + "For a new database, set storage.migrate-from-yaml to false.");
        }
        players.importFiles(playerFiles);
        vouchers.importFiles(voucherFiles);
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO storage_meta (key) VALUES ('yaml-import-complete')");
        }
        return "Imported " + playerFiles.size() + " YAML player profiles and " + voucherFiles.size()
                + " YAML vouchers into data.db.";
    }

    private static List<Path> yamlFiles(Path directory) throws IOException {
        List<Path> files = new ArrayList<>();
        if (Files.notExists(directory)) {
            return files;
        }
        try (var entries = Files.newDirectoryStream(directory, "*.yml")) {
            for (Path entry : entries) {
                files.add(entry);
            }
        }
        return files;
    }

    @Override
    public void close() throws IOException {
        try {
            connection.close();
        } catch (SQLException exception) {
            throw new IOException("Could not close ChadTag data.db.", exception);
        }
    }

    @FunctionalInterface
    private interface RecordReader<T> {
        T read(UUID id, String contents, String source) throws IOException;
    }

    private final class SqliteRecords<T> implements RecordStore<T> {
        private final String table;
        private final Function<T, UUID> recordId;
        private final Function<T, String> encode;
        private final RecordReader<T> read;
        private final Function<UUID, T> missingRecord;

        private SqliteRecords(String table, Function<T, UUID> recordId, Function<T, String> encode, RecordReader<T> read,
                              Function<UUID, T> missingRecord) {
            this.table = table;
            this.recordId = recordId;
            this.encode = encode;
            this.read = read;
            this.missingRecord = missingRecord;
        }

        private void createTable() throws SQLException {
            try (var statement = connection.createStatement()) {
                statement.executeUpdate("CREATE TABLE IF NOT EXISTS " + table
                        + " (id TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)");
            }
        }

        private boolean hasRecords() throws SQLException {
            try (var statement = connection.createStatement();
                 var result = statement.executeQuery("SELECT 1 FROM " + table + " LIMIT 1")) {
                return result.next();
            }
        }

        private void importFiles(List<Path> files) throws IOException {
            for (Path file : files) {
                String filename = file.getFileName().toString();
                UUID id;
                try {
                    id = UUID.fromString(filename.substring(0, filename.length() - 4));
                    if (!filename.equals(id + ".yml")) {
                        throw new IllegalArgumentException("Expected a canonical UUID filename.");
                    }
                } catch (IllegalArgumentException exception) {
                    throw new IOException("Invalid ChadTag YAML save filename: " + file, exception);
                }
                save(read.read(id, Files.readString(file), file.toString()));
            }
        }

        private int copyTo(ImportRecord<T> sink) throws SQLException, IOException {
            int count = 0;
            try (var query = connection.createStatement();
                 var rows = query.executeQuery("SELECT id, payload FROM " + table)) {
                while (rows.next()) {
                    String key = rows.getString("id");
                    UUID id;
                    try {
                        id = UUID.fromString(key);
                        if (!id.toString().equals(key)) {
                            throw new IllegalArgumentException("Expected a canonical UUID.");
                        }
                    } catch (IllegalArgumentException exception) {
                        throw new IOException("Invalid record ID in SQLite table " + table, exception);
                    }
                    sink.accept(read.read(id, rows.getString("payload"), "data.db/" + table + "/" + id));
                    count++;
                }
            }
            return count;
        }

        @Override
        public T load(UUID id) throws IOException {
            try (var statement = connection.prepareStatement("SELECT payload FROM " + table + " WHERE id = ?")) {
                statement.setString(1, id.toString());
                try (var result = statement.executeQuery()) {
                    return result.next() ? read.read(id, result.getString(1), "data.db/" + table + "/" + id)
                            : missingRecord.apply(id);
                }
            } catch (SQLException exception) {
                throw new IOException("Could not read data.db/" + table + "/" + id, exception);
            }
        }

        @Override
        public void save(T record) throws IOException {
            UUID id = recordId.apply(record);
            try (var statement = connection.prepareStatement("INSERT INTO " + table + " (id, payload) VALUES (?, ?) "
                    + "ON CONFLICT(id) DO UPDATE SET payload = excluded.payload")) {
                statement.setString(1, id.toString());
                statement.setString(2, encode.apply(record));
                statement.executeUpdate();
            } catch (SQLException exception) {
                throw new IOException("Could not save data.db/" + table + "/" + id, exception);
            }
        }
    }
}
