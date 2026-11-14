package basementhost.randomchad.model;

import java.util.Locale;

public enum NameColorMode {
    PREFIX,
    CUSTOM;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static NameColorMode parse(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
