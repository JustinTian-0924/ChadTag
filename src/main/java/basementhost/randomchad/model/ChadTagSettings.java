package basementhost.randomchad.model;

public record ChadTagSettings(boolean enabled, String language, long permissionCheckTicks, long autosaveTicks,
                              AttributeSettings attributes, NameColorSettings nameColors, ChatColorSettings chatColors,
                              long expirationCheckTicks, ExpiryReminderSettings expiryReminders, StorageSettings storage,
                              ConfigSyncSettings configSync) {
    public boolean usesConfigSync() {
        return storage.mode() == StorageSettings.Mode.MARIADB && configSync.enabled();
    }
}
