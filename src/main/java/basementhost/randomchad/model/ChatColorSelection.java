package basementhost.randomchad.model;

public record ChatColorSelection(ChatColorMode mode, String colorId) {
    public ChatColorSelection {
        if (mode == null || (mode == ChatColorMode.CUSTOM && colorId == null)
                || (colorId != null && !TagDefinition.isValidId(colorId))) {
            throw new IllegalArgumentException("Invalid chat color selection.");
        }
    }

    public static ChatColorSelection defaults() {
        return new ChatColorSelection(ChatColorMode.DEFAULT, null);
    }

    public ChatColorSelection withMode(ChatColorMode next) {
        return new ChatColorSelection(next, colorId);
    }
}
