package basementhost.randomchad.model;

public record ConfigSyncSettings(boolean enabled, String group, int priority, long checkTicks) {
    public ConfigSyncSettings {
        if (!group.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw new IllegalArgumentException("config-sync.group must be 1-64 letters, digits, underscores or hyphens.");
        }
    }

    public long leaseMillis() {
        return Math.max(30_000, checkTicks * 150);
    }
}
