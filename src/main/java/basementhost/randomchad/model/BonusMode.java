package basementhost.randomchad.model;

import java.util.Locale;

// Percentages use human-readable values: 5 means 5%, not 500%.
public enum BonusMode {
    FLAT,
    BASE_PERCENT,
    TOTAL_PERCENT;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static BonusMode parse(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
