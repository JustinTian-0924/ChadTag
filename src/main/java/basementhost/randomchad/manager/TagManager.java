package basementhost.randomchad.manager;

import basementhost.randomchad.model.AttributeBonus;
import basementhost.randomchad.model.BonusMode;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.model.TagPosition;
import basementhost.randomchad.util.ConfigValues;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.NamespacedKey;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

public final class TagManager {
    private Map<String, TagDefinition> definitions = Map.of();

    public Map<String, TagDefinition> load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        ConfigValues.integer(yaml, "schema-version", 1, 1, 1);
        ConfigurationSection tags = yaml.getConfigurationSection("tags");
        if (tags == null) {
            throw new IllegalArgumentException("tags.yml requires a 'tags' section (use tags: {} for an empty catalog).");
        }

        Map<String, TagDefinition> loaded = new LinkedHashMap<>();
        for (String id : tags.getKeys(false)) {
            if (!TagDefinition.isValidId(id)) {
                throw new IllegalArgumentException("Invalid tag ID: " + id + ". Use lowercase letters, digits, _ or -.");
            }
            ConfigurationSection tag = tags.getConfigurationSection(id);
            if (tag == null) {
                throw new IllegalArgumentException("Tag '" + id + "' must be a section.");
            }
            try {
                String display = ConfigValues.text(tag, "display", null);
                List<String> description = ConfigValues.texts(tag, "description");
                MiniMessage.miniMessage().deserialize(display);
                for (String line : description) {
                    MiniMessage.miniMessage().deserialize(line);
                }
                String permission = ConfigValues.text(tag, "permission", "").trim();
                if (!permission.isEmpty() && !permission.matches("[a-z0-9][a-z0-9._-]*")) {
                    throw new IllegalArgumentException("permission must be a lowercase permission node or empty text.");
                }
                TagPosition position = TagPosition.parse(ConfigValues.text(tag, "position", null));
                Material icon = Material.matchMaterial(ConfigValues.text(tag, "icon",
                        position == TagPosition.PREFIX ? "NAME_TAG" : "PAPER"));
                if (icon == null || !icon.isItem() || icon.isAir()) {
                    throw new IllegalArgumentException("icon must name a non-air item material.");
                }
                loaded.put(id, new TagDefinition(
                        id,
                        position,
                        ConfigValues.text(tag, "name", id),
                        display,
                        icon,
                        description,
                        ConfigValues.text(tag, "unlock-hint", ""),
                        permission,
                        ConfigValues.bool(tag, "enabled", true),
                        loadAttributes(tag)
                ));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Tag '" + id + "': " + exception.getMessage(), exception);
            }
        }
        return Collections.unmodifiableMap(loaded);
    }

    private List<AttributeBonus> loadAttributes(ConfigurationSection tag) {
        if (!tag.contains("attributes")) {
            return List.of();
        }
        ConfigurationSection attributes = tag.getConfigurationSection("attributes");
        if (attributes == null) {
            throw new IllegalArgumentException("attributes must be a section (use attributes: {} for cosmetic tags).");
        }
        List<AttributeBonus> result = new ArrayList<>();
        Set<NamespacedKey> seen = new HashSet<>();
        for (String attributeName : attributes.getKeys(false)) {
            NamespacedKey key = NamespacedKey.fromString(attributeName);
            if (key == null || RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE).get(key) == null || !seen.add(key)) {
                throw new IllegalArgumentException("Unknown Paper attribute: " + attributeName);
            }
            ConfigurationSection entry = attributes.getConfigurationSection(attributeName);
            if (entry == null || !(entry.get("value") instanceof Number number) || !Double.isFinite(number.doubleValue())) {
                throw new IllegalArgumentException("Attribute '" + attributeName + "' requires a finite numeric value.");
            }
            result.add(new AttributeBonus(key,
                    BonusMode.parse(ConfigValues.text(entry, "mode", "total_percent")), number.doubleValue()));
        }
        return List.copyOf(result);
    }

    public void replaceAll(Map<String, TagDefinition> loaded) {
        definitions = Collections.unmodifiableMap(new LinkedHashMap<>(loaded));
    }

    public TagDefinition find(String id) {
        return id == null ? null : definitions.get(id);
    }

    public Collection<TagDefinition> all() {
        return definitions.values();
    }
}
