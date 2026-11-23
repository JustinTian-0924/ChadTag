package basementhost.randomchad.model;

import java.util.List;

public record ExpiryReminderSettings(boolean enabled, boolean equippedOnly, List<Long> thresholds) {
    public ExpiryReminderSettings {
        if (thresholds.stream().anyMatch(threshold -> threshold <= 0)) {
            throw new IllegalArgumentException("Expiry reminder thresholds must be positive.");
        }
        thresholds = thresholds.stream().distinct().sorted().toList();
    }

    public static ExpiryReminderSettings defaults() {
        return new ExpiryReminderSettings(true, true, List.of(600_000L, 3_600_000L, 86_400_000L));
    }

    public long dueThreshold(long remainingMillis, long lastThreshold) {
        if (!enabled || remainingMillis <= 0) {
            return 0;
        }
        // Choose the most urgent threshold already reached. Skip earlier reminders missed while offline.
        for (long threshold : thresholds) {
            if (remainingMillis <= threshold) {
                return lastThreshold == 0 || threshold < lastThreshold ? threshold : 0;
            }
        }
        return 0;
    }
}
