package basementhost.randomchad.model;

import org.bukkit.Material;

import java.util.List;
import java.util.regex.Pattern;

public record TagDefinition(
        String id,
        TagPosition position,
        String name,
        String display,
        Material icon,
        List<String> description,
        String unlockHint,
        String permission,
        boolean enabled,
        List<AttributeBonus> attributes,
        String category,
        int order
) {
    private static final Pattern VALID_ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    public TagDefinition {
        if (!isValidId(id) || position == null || name == null || name.isBlank()
                || display == null || display.isBlank() || icon == null || !icon.isItem() || icon.isAir()
                || unlockHint == null || permission == null
                || category == null || (!category.isEmpty() && !isValidId(category))) {
            throw new IllegalArgumentException("Invalid tag definition: " + id);
        }
        description = List.copyOf(description);
        attributes = List.copyOf(attributes);
    }

    public boolean hasAttributes() {
        return !attributes.isEmpty();
    }

    public static boolean isValidId(String id) {
        return id != null && VALID_ID.matcher(id).matches();
    }
}
