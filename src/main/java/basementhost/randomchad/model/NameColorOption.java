package basementhost.randomchad.model;

import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

public record NameColorOption(String id, String name, TextColor color, Material icon) {
    public NameColorOption {
        if (id == null || !id.matches("[a-z0-9][a-z0-9_-]{0,63}") || name == null || name.isBlank()
                || color == null || icon == null || !icon.isItem() || icon.isAir()) {
            throw new IllegalArgumentException("Invalid name color option: " + id);
        }
    }
}
