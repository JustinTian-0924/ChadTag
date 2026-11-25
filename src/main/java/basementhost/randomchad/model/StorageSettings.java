package basementhost.randomchad.model;

public record StorageSettings(Mode mode, boolean migrateFromYaml) {
    public StorageSettings {
        if (migrateFromYaml && mode != Mode.SQLITE) {
            throw new IllegalArgumentException("storage.migrate-from-yaml requires storage.mode: sqlite.");
        }
    }

    public enum Mode {
        YAML,
        SQLITE
    }
}
