package basementhost.randomchad.model;

import org.bukkit.Material;

public record TagCategory(String id, String name, Material icon, int order) {
    public TagCategory {
        if (!TagDefinition.isValidId(id) || name == null || name.isBlank()
                || icon == null || !icon.isItem() || icon.isAir()) {
            throw new IllegalArgumentException("Category requires a valid ID, a name and a non-air item icon.");
        }
    }
}
