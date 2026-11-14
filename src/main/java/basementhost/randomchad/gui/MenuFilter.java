package basementhost.randomchad.gui;

import java.util.Locale;

public enum MenuFilter {
    ALL,
    UNLOCKED,
    LOCKED;

    public MenuFilter next() {
        return values()[(ordinal() + 1) % values().length];
    }

    public boolean accepts(boolean unlocked) {
        return this == ALL || (this == UNLOCKED) == unlocked;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
