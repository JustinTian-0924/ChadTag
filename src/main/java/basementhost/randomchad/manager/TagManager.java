package basementhost.randomchad.manager;

import basementhost.randomchad.model.AttributeBonus;
import basementhost.randomchad.model.BonusMode;
import basementhost.randomchad.model.TagCatalog;
import basementhost.randomchad.model.TagCategory;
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
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

public final class TagManager {
    private TagCatalog catalog = new TagCatalog(Map.of(), Map.of());

    public TagCatalog load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(file);
        return loadCatalog(yaml);
    }

    public TagCatalog load(String source) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(source);
        return loadCatalog(yaml);
    }

    public TagCatalog loadCatalog(YamlConfiguration yaml) {
        ConfigValues.integer(yaml, "schema-version", 1, 1, 1);
        Map<String, TagCategory> categories = loadCategories(yaml);
        ConfigurationSection tags = yaml.getConfigurationSection("tags");
        if (tags == null) {
            throw new IllegalArgumentException("tags.yml requires a 'tags' section (use tags: {} for an empty catalog).");
        }

        List<TagDefinition> loaded = new ArrayList<>();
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
                String category = ConfigValues.text(tag, "category", "").trim();
                if (!category.isEmpty() && !categories.containsKey(category)) {
                    throw new IllegalArgumentException("Unknown category: " + category);
                }
                loaded.add(new TagDefinition(
                        id,
                        position,
                        ConfigValues.text(tag, "name", id),
                        display,
                        icon,
                        description,
                        ConfigValues.text(tag, "unlock-hint", ""),
                        permission,
                        ConfigValues.bool(tag, "enabled", true),
                        loadAttributes(tag),
                        category,
                        (int) ConfigValues.integer(tag, "order", 0, Integer.MIN_VALUE, Integer.MAX_VALUE)
                ));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Tag '" + id + "': " + exception.getMessage(), exception);
            }
        }
        Map<String, Integer> categoryIndex = new HashMap<>();
        for (String id : categories.keySet()) {
            categoryIndex.put(id, categoryIndex.size());
        }
        // Java's stable sort keeps YAML declaration order when ranks match.
        loaded.sort(Comparator.comparingInt((TagDefinition tag) -> categoryIndex.getOrDefault(tag.category(), categories.size()))
                .thenComparingInt(TagDefinition::order));
        Map<String, TagDefinition> sorted = new LinkedHashMap<>();
        for (TagDefinition tag : loaded) {
            sorted.put(tag.id(), tag);
        }
        return new TagCatalog(categories, sorted);
    }

    private Map<String, TagCategory> loadCategories(YamlConfiguration yaml) {
        if (!yaml.contains("categories")) {
            return Map.of();
        }
        ConfigurationSection section = yaml.getConfigurationSection("categories");
        if (section == null) {
            throw new IllegalArgumentException("categories must be a section (use categories: {} for no categories).");
        }
        List<TagCategory> categories = new ArrayList<>();
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            try {
                if (entry == null || !Set.of("name", "icon", "order").containsAll(entry.getKeys(false))) {
                    throw new IllegalArgumentException("Category must be a section with only name, icon and order.");
                }
                categories.add(new TagCategory(id, ConfigValues.text(entry, "name", id),
                        Material.matchMaterial(ConfigValues.text(entry, "icon", "BOOK")),
                        (int) ConfigValues.integer(entry, "order", 0, Integer.MIN_VALUE, Integer.MAX_VALUE)));
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Category '" + id + "': " + exception.getMessage(), exception);
            }
        }
        categories.sort(Comparator.comparingInt(TagCategory::order));
        Map<String, TagCategory> sorted = new LinkedHashMap<>();
        for (TagCategory category : categories) {
            sorted.put(category.id(), category);
        }
        return sorted;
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

    public YamlConfiguration exportCatalog(TagCatalog catalog) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema-version", 1);
        ConfigurationSection categories = yaml.createSection("categories");
        for (TagCategory category : catalog.categories().values()) {
            ConfigurationSection section = categories.createSection(category.id());
            section.set("name", category.name());
            section.set("icon", category.icon().name());
            section.set("order", category.order());
        }
        ConfigurationSection tags = yaml.createSection("tags");
        for (TagDefinition tag : catalog.definitions().values()) {
            ConfigurationSection section = tags.createSection(tag.id());
            section.set("enabled", tag.enabled());
            section.set("position", tag.position().key());
            section.set("name", tag.name());
            section.set("category", tag.category());
            section.set("order", tag.order());
            section.set("display", tag.display());
            section.set("icon", tag.icon().name());
            section.set("description", tag.description());
            section.set("unlock-hint", tag.unlockHint());
            section.set("permission", tag.permission());
            ConfigurationSection attributes = section.createSection("attributes");
            for (AttributeBonus bonus : tag.attributes()) {
                ConfigurationSection entry = attributes.createSection(bonus.attribute().asString());
                entry.set("mode", bonus.mode().key());
                entry.set("value", bonus.value());
            }
        }
        return yaml;
    }

    public void replaceAll(TagCatalog loaded) {
        catalog = loaded;
    }

    public TagDefinition find(String id) {
        return id == null ? null : catalog.definitions().get(id);
    }

    public Collection<TagDefinition> all() {
        return catalog.definitions().values();
    }

    public Collection<TagCategory> categories() {
        return catalog.categories().values();
    }

    public TagCategory category(String id) {
        return catalog.categories().get(id);
    }
}
