package basementhost.randomchad.util;

import basementhost.randomchad.lang.LanguageManager;
import basementhost.randomchad.model.PlayerTagData;
import net.kyori.adventure.text.Component;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

public final class TimedTagText {
    private static final DateTimeFormatter UTC = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC);

    private TimedTagText() {
    }

    public static List<Component> details(LanguageManager language, PlayerTagData data, String id) {
        Long expiresAt = id == null ? null : data.temporaryGrants().get(id);
        long now = System.currentTimeMillis();
        if (!TimedGrantMath.active(expiresAt, now)) {
            return List.of();
        }
        long seconds = TimedGrantMath.remainingSeconds(expiresAt, now);
        return List.of(remaining(language, seconds),
                language.getMessage("time.expires-at", Map.of("time", expiresAt(expiresAt))));
    }

    public static Component reminder(LanguageManager language, String tagName, long expiresAt, long now) {
        Component remaining = remaining(language, TimedGrantMath.remainingSeconds(expiresAt, now));
        return language.getMessage("time.reminder", Map.of("tag", tagName), Map.of("remaining", remaining));
    }

    private static Component remaining(LanguageManager language, long seconds) {
        return language.getMessage("time.remaining", durationValues(seconds));
    }

    public static Component duration(LanguageManager language, long seconds) {
        return language.getMessage("voucher.duration", durationValues(seconds));
    }

    private static Map<String, String> durationValues(long seconds) {
        return Map.of("days", Long.toString(seconds / 86_400),
                "hours", Long.toString(seconds / 3_600 % 24), "minutes", Long.toString(seconds / 60 % 60),
                "seconds", Long.toString(seconds % 60));
    }

    public static String expiresAt(long epochMillis) {
        return UTC.format(Instant.ofEpochMilli(epochMillis));
    }
}
