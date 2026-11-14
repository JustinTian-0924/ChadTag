package basementhost.randomchad.model;

public record NameColorSelection(NameColorMode mode, String colorId) {
    public NameColorSelection {
        if (mode == null || (mode == NameColorMode.CUSTOM && colorId == null)
                || (colorId != null && !colorId.matches("[a-z0-9][a-z0-9_-]{0,63}"))) {
            throw new IllegalArgumentException("Invalid name color selection.");
        }
    }

    public static NameColorSelection prefix() {
        return new NameColorSelection(NameColorMode.PREFIX, null);
    }

    public NameColorSelection followPrefix() {
        return new NameColorSelection(NameColorMode.PREFIX, colorId);
    }
}
