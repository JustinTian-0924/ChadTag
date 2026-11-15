package basementhost.randomchad.model;

import java.util.Locale;

public enum ChatColorMode {
    DEFAULT, CUSTOM, NAME, PREFIX, SUFFIX;

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static ChatColorMode parse(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
