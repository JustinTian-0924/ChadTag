package basementhost.randomchad.model;

public enum AttributeRefreshMode {
    HYBRID("hybrid"), PERIODIC("periodic"), TITLE_ONLY("title-only");

    private final String key;

    AttributeRefreshMode(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public static AttributeRefreshMode parse(String value) {
        for (AttributeRefreshMode mode : values()) {
            if (mode.key.equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }
        throw new IllegalArgumentException("attribute-refresh-mode must be hybrid, periodic or title-only.");
    }
}
