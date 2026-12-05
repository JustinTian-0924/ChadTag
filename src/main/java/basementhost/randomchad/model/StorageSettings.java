package basementhost.randomchad.model;

public record StorageSettings(Mode mode, boolean migrateFromYaml, boolean importFromSqlite, MariaDb mariaDb) {
    public StorageSettings {
        if (migrateFromYaml && mode != Mode.SQLITE) {
            throw new IllegalArgumentException("storage.migrate-from-yaml requires storage.mode: sqlite.");
        }
        if (mode == Mode.MARIADB && mariaDb == null) {
            throw new IllegalArgumentException("mysql_settings is required in MariaDB mode.");
        }
        if (importFromSqlite && mode != Mode.MARIADB) {
            throw new IllegalArgumentException("storage.import-from-sqlite requires storage.mode: mariadb.");
        }
    }

    public enum Mode {
        YAML,
        SQLITE,
        MARIADB
    }

    public record MariaDb(String jdbcUrl, String username, String password, long refreshTicks) {
        public MariaDb {
            if (!jdbcUrl.startsWith("jdbc:mariadb://") || username.isBlank()) {
                throw new IllegalArgumentException("MariaDB storage requires a valid connection address and user.");
            }
        }

        @Override
        public String toString() {
            return "MariaDB settings (refresh every " + refreshTicks + " ticks)";
        }
    }
}
