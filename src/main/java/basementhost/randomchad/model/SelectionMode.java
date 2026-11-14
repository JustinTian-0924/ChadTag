package basementhost.randomchad.model;

import java.util.Locale;

public enum SelectionMode {
    DISPLAY,
    ATTRIBUTES,
    BOTH;

    public boolean includesDisplay() {
        return this != ATTRIBUTES;
    }

    public boolean includesAttributes() {
        return this != DISPLAY;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static SelectionMode parse(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}
