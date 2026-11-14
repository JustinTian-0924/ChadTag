package basementhost.randomchad.model;

import java.util.Locale;

public enum TagPosition {
    PREFIX,
    SUFFIX;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static TagPosition parse(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
