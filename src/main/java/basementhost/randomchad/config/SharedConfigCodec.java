package basementhost.randomchad.config;

import basementhost.randomchad.manager.TagManager;
import basementhost.randomchad.model.SharedTagConfig;
import basementhost.randomchad.model.SharedTagConfig.Rules;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.Comparator;
import java.util.Set;

public final class SharedConfigCodec {
    private static final String RULES = "shared-settings";
    private static final Set<String> RULE_KEYS = Set.of("name-color", "chat-color", "attribute-limits", "expiry-reminders");
    private final TagManager tags;

    public SharedConfigCodec(TagManager tags) {
        this.tags = tags;
    }

    public SharedTagConfig decode(String yaml) throws InvalidConfigurationException {
        YamlConfiguration document = new YamlConfiguration();
        document.loadFromString(yaml);
        ConfigurationSection section = document.getConfigurationSection(RULES);
        if (document.contains(RULES) && (section == null || !RULE_KEYS.containsAll(section.getKeys(false)))) {
            throw new IllegalArgumentException("Invalid shared-settings section in configuration snapshot.");
        }
        Rules rules = section == null ? null : SettingsLoader.loadSharedRules(section);
        return new SharedTagConfig(tags.loadCatalog(document), rules);
    }

    public String encode(SharedTagConfig snapshot) {
        YamlConfiguration document = tags.exportCatalog(snapshot.catalog());
        if (snapshot.rules() != null) {
            writeRules(document.createSection(RULES), snapshot.rules());
        }
        return document.saveToString();
    }

    static void writeRules(ConfigurationSection section, Rules rules) {
        section.set("name-color.fallback", rules.nameColors().fallback().asHexString());
        ConfigurationSection names = section.createSection("name-color.palette");
        for (var color : rules.nameColors().palette().values()) {
            var option = names.createSection(color.id());
            option.set("name", color.name());
            option.set("color", color.color().asHexString());
            option.set("icon", color.icon().name());
        }
        ConfigurationSection chat = section.createSection("chat-color.palette");
        for (var color : rules.chatColors().palette().values()) {
            var option = chat.createSection(color.id());
            option.set("name", color.name());
            option.set("colors", color.style().colors().stream().map(TextColor::asHexString).toList());
            option.set("icon", color.icon().name());
            option.set("permission", color.permission());
            option.set("unlock-hint", color.unlockHint());
        }
        ConfigurationSection limits = section.createSection("attribute-limits");
        rules.attributeLimits().entrySet().stream().sorted(Comparator.comparing(entry -> entry.getKey().asString())).forEach(entry -> {
            var fields = limits.createSection(entry.getKey().asString());
            var cap = entry.getValue();
            writeLimit(fields, "max-increase", cap.maxIncrease());
            writeLimit(fields, "max-increase-percent", cap.maxIncreasePercent());
            writeLimit(fields, "max-decrease", cap.maxDecrease());
            writeLimit(fields, "max-decrease-percent", cap.maxDecreasePercent());
        });
        var reminders = rules.expiryReminders();
        section.set("expiry-reminders.enabled", reminders.enabled());
        section.set("expiry-reminders.equipped-only", reminders.equippedOnly());
        section.set("expiry-reminders.before", reminders.thresholds().stream().map(value -> value / 1000 + "s").toList());
    }

    private static void writeLimit(ConfigurationSection section, String name, double value) {
        if (Double.isFinite(value)) {
            section.set(name, value);
        }
    }
}
