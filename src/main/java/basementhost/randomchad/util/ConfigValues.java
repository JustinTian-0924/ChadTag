package basementhost.randomchad.util;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;

// Reject mistyped configuration values instead of silently substituting defaults.
public final class ConfigValues {
    private ConfigValues() {
    }

    public static String text(ConfigurationSection section, String key, String fallback) {
        Object value = section.get(key);
        if (value == null && fallback != null) {
            return fallback;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(section.getCurrentPath() + "." + key + " must be text.");
        }
        return text;
    }

    public static boolean bool(ConfigurationSection section, String key, boolean fallback) {
        Object value = section.get(key);
        if (value == null) {
            return fallback;
        }
        if (!(value instanceof Boolean result)) {
            throw new IllegalArgumentException(key + " must be true or false.");
        }
        return result;
    }

    public static long integer(ConfigurationSection section, String key, long fallback, long min, long max) {
        Object value = section.get(key);
        if (value == null) {
            value = fallback;
        }
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                || number.doubleValue() != number.longValue() || number.longValue() < min || number.longValue() > max) {
            throw new IllegalArgumentException(key + " must be an integer between " + min + " and " + max + ".");
        }
        return number.longValue();
    }

    public static List<String> texts(ConfigurationSection section, String key) {
        Object value = section.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> values)) {
            throw new IllegalArgumentException(key + " must be a list of text values.");
        }
        List<String> result = new ArrayList<>();
        for (Object entry : values) {
            if (!(entry instanceof String text)) {
                throw new IllegalArgumentException(key + " must contain only text values.");
            }
            result.add(text);
        }
        return List.copyOf(result);
    }
}
