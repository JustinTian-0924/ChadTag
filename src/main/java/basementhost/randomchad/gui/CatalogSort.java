package basementhost.randomchad.gui;

import java.util.Locale;

public enum CatalogSort {
    STATUS, CONFIGURED;

    public CatalogSort next() {
        return this == STATUS ? CONFIGURED : STATUS;
    }

    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
