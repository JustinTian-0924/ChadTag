package basementhost.randomchad.model;

import org.bukkit.Material;

public record ChatColorOption(String id, String name, ChatColorStyle style, Material icon,
                              String permission, String unlockHint) {
    public ChatColorOption {
        if (!TagDefinition.isValidId(id) || name == null || name.isBlank() || style == null || icon == null
                || !icon.isItem() || icon.isAir() || permission == null || unlockHint == null
                || (!permission.isEmpty() && !permission.matches("[a-z0-9_.:*\\-]{1,256}"))) {
            throw new IllegalArgumentException("Invalid chat color option: " + id);
        }
    }
}
