package basementhost.randomchad.config;

import basementhost.randomchad.model.ChadTagSettings;
import basementhost.randomchad.model.AttributeLimit;
import basementhost.randomchad.model.AttributeSettings;
import basementhost.randomchad.model.AttributeRefreshMode;
import basementhost.randomchad.model.AttributeRefreshTrigger;
import basementhost.randomchad.model.NameColorSettings;
import basementhost.randomchad.model.NameColorOption;
import basementhost.randomchad.model.ChatColorOption;
import basementhost.randomchad.model.ChatColorSettings;
import basementhost.randomchad.model.ChatColorStyle;
import basementhost.randomchad.model.ExpiryReminderSettings;
import basementhost.randomchad.model.ConfigSyncSettings;
import basementhost.randomchad.model.StorageSettings;
import basementhost.randomchad.model.SharedTagConfig.Rules;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.util.ConfigValues;
import basementhost.randomchad.util.NameColorUtil;
import basementhost.randomchad.util.TimedGrantMath;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.NamespacedKey;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.EnumSet;

public final class SettingsLoader {
    private SettingsLoader() {
    }

    public static ChadTagSettings load(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.load(file);
        return new ChadTagSettings(
                ConfigValues.bool(config, "enable", true),
                ConfigValues.text(config, "lang", "en_us.yml").trim(),
                ConfigValues.integer(config, "permission-check-interval-ticks", 100, 20, 72000),
                ConfigValues.integer(config, "autosave-interval-seconds", 60, 10, 3600) * 20,
                loadAttributes(config),
                loadNameColors(config),
                loadChatColors(config),
                ConfigValues.integer(config, "expiration-check-interval-ticks", 20, 1, 1200),
                loadExpiryReminders(config),
                loadStorage(config),
                loadConfigSync(config)
        );
    }

    private static ConfigSyncSettings loadConfigSync(YamlConfiguration config) {
        if (!config.contains("config-sync")) {
            return new ConfigSyncSettings(true, "default", 0, 100);
        }
        ConfigurationSection section = config.getConfigurationSection("config-sync");
        if (section == null || !Set.of("enabled", "group", "priority", "check-interval-ticks")
                .containsAll(section.getKeys(false))) {
            throw new IllegalArgumentException("Unknown option in config-sync.");
        }
        return new ConfigSyncSettings(ConfigValues.bool(section, "enabled", true),
                ConfigValues.text(section, "group", "default").trim(),
                (int) ConfigValues.integer(section, "priority", 0, Integer.MIN_VALUE, Integer.MAX_VALUE),
                ConfigValues.integer(section, "check-interval-ticks", 100, 20, 1200));
    }

    private static StorageSettings loadStorage(YamlConfiguration config) {
        if (!config.contains("storage")) {
            return new StorageSettings(StorageSettings.Mode.YAML, false, false, null);
        }
        ConfigurationSection section = config.getConfigurationSection("storage");
        if (section == null || !Set.of("mode", "migrate-from-yaml", "import-from-sqlite",
                        "refresh-interval-ticks", "ssl-mode", "mariadb")
                .containsAll(section.getKeys(false))) {
            throw new IllegalArgumentException("Unknown storage option. Check the storage section in config.yml.");
        }
        StorageSettings.Mode mode = switch (ConfigValues.text(section, "mode", "yaml").trim().toLowerCase(Locale.ROOT)) {
            case "yaml" -> StorageSettings.Mode.YAML;
            case "sqlite" -> StorageSettings.Mode.SQLITE;
            case "mariadb" -> StorageSettings.Mode.MARIADB;
            default -> throw new IllegalArgumentException("storage.mode must be yaml, sqlite or mariadb.");
        };
        StorageSettings.MariaDb mariaDb = mode == StorageSettings.Mode.MARIADB ? loadMariaDb(config, section) : null;
        return new StorageSettings(mode, ConfigValues.bool(section, "migrate-from-yaml", false),
                ConfigValues.bool(section, "import-from-sqlite", false), mariaDb);
    }

    private static StorageSettings.MariaDb loadMariaDb(YamlConfiguration config, ConfigurationSection storage) {
        if (!config.contains("mysql_settings") && storage.isConfigurationSection("mariadb")) {
            // Keep previously configured servers working until they move their connection fields.
            ConfigurationSection legacy = storage.getConfigurationSection("mariadb");
            if (!Set.of("jdbc-url", "username", "password", "refresh-interval-ticks").containsAll(legacy.getKeys(false))) {
                throw new IllegalArgumentException("Unknown option in legacy storage.mariadb.");
            }
            return new StorageSettings.MariaDb(ConfigValues.text(legacy, "jdbc-url", "").trim(),
                    ConfigValues.text(legacy, "username", "").trim(), ConfigValues.text(legacy, "password", ""),
                    ConfigValues.integer(legacy, "refresh-interval-ticks", 100, 20, 1200));
        }
        ConfigurationSection mysql = config.getConfigurationSection("mysql_settings");
        if (mysql == null || !Set.of("host", "port", "database", "user", "password").containsAll(mysql.getKeys(false))) {
            throw new IllegalArgumentException("MariaDB mode requires mysql_settings with host, port, database, user and password.");
        }
        String host = ConfigValues.text(mysql, "host", "").trim();
        int port = (int) ConfigValues.integer(mysql, "port", 3306, 1, 65535);
        String database = ConfigValues.text(mysql, "database", "");
        String user = ConfigValues.text(mysql, "user", "").trim();
        String password = ConfigValues.text(mysql, "password", "");
        if (host.isEmpty() || database.isBlank() || user.isEmpty()) {
            throw new IllegalArgumentException("mysql_settings.host, database and user must be nonempty.");
        }
        if (database.indexOf('?') >= 0 || database.indexOf('/') >= 0 || database.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("mysql_settings.database must be a database name without URL separators or control characters.");
        }
        String sslMode = ConfigValues.text(storage, "ssl-mode", "disable").trim().toLowerCase(Locale.ROOT);
        if (!Set.of("disable", "trust", "verify-ca", "verify-full").contains(sslMode)) {
            throw new IllegalArgumentException("storage.ssl-mode must be disable, trust, verify-ca or verify-full.");
        }
        return new StorageSettings.MariaDb("jdbc:mariadb://" + mariaDbAuthority(host, port) + "/" + database + "?sslMode=" + sslMode,
                user, password, ConfigValues.integer(storage, "refresh-interval-ticks", 100, 20, 1200));
    }

    private static String mariaDbAuthority(String host, int port) {
        String expectedHost = host.contains(":") && !host.startsWith("[") ? "[" + host + "]" : host;
        try {
            URI address = new URI("mariadb", null, host, port, null, null, null);
            if (expectedHost.equals(address.getHost()) && address.getPort() == port) {
                return address.getRawAuthority();
            }
        } catch (URISyntaxException exception) {
            // Use a configuration error without including the original value.
        }
        throw new IllegalArgumentException("mysql_settings.host must be a hostname or IP address.");
    }

    public static Rules loadSharedRules(ConfigurationSection config) {
        return new Rules(loadNameColors(config), loadChatColors(config), loadAttributeLimits(config), loadExpiryReminders(config));
    }

    private static ExpiryReminderSettings loadExpiryReminders(ConfigurationSection config) {
        ExpiryReminderSettings defaults = ExpiryReminderSettings.defaults();
        if (!config.contains("expiry-reminders")) {
            return defaults;
        }
        ConfigurationSection section = config.getConfigurationSection("expiry-reminders");
        if (section == null || !Set.of("enabled", "equipped-only", "before").containsAll(section.getKeys(false))) {
            throw new IllegalArgumentException("expiry-reminders only accepts enabled, equipped-only and before.");
        }
        var thresholds = section.contains("before") ? ConfigValues.texts(section, "before").stream()
                .map(TimedGrantMath::parseDuration).toList() : defaults.thresholds();
        return new ExpiryReminderSettings(ConfigValues.bool(section, "enabled", defaults.enabled()),
                ConfigValues.bool(section, "equipped-only", defaults.equippedOnly()), thresholds);
    }

    private static ChatColorSettings loadChatColors(ConfigurationSection config) {
        if (!config.contains("chat-color")) {
            return ChatColorSettings.defaults();
        }
        ConfigurationSection section = config.getConfigurationSection("chat-color");
        if (section == null || !Set.of("palette").containsAll(section.getKeys(false))) {
            throw new IllegalArgumentException("chat-color requires a section containing only palette.");
        }
        if (!section.contains("palette")) {
            return ChatColorSettings.defaults();
        }
        ConfigurationSection palette = section.getConfigurationSection("palette");
        if (palette == null) {
            throw new IllegalArgumentException("chat-color.palette must be a section (use {} for no custom colors).");
        }
        Map<String, ChatColorOption> options = new LinkedHashMap<>();
        for (String id : palette.getKeys(false)) {
            ConfigurationSection option = palette.getConfigurationSection(id);
            if (!TagDefinition.isValidId(id) || option == null
                    || !Set.of("name", "colors", "icon", "permission", "unlock-hint").containsAll(option.getKeys(false))) {
                throw new IllegalArgumentException("Invalid chat color option: " + id);
            }
            if (!option.isList("colors")) {
                throw new IllegalArgumentException("Chat color colors must be a list: " + id);
            }
            var colors = ConfigValues.texts(option, "colors").stream().map(NameColorUtil::parse).toList();
            options.put(id, new ChatColorOption(id, ConfigValues.text(option, "name", id), new ChatColorStyle(colors),
                    Material.matchMaterial(ConfigValues.text(option, "icon", "WHITE_DYE")),
                    ConfigValues.text(option, "permission", "chadtag.chatcolor.option." + id).trim(),
                    ConfigValues.text(option, "unlock-hint", "")));
        }
        return new ChatColorSettings(options);
    }

    private static NameColorSettings loadNameColors(ConfigurationSection config) {
        NameColorSettings defaults = NameColorSettings.defaults();
        if (!config.contains("name-color")) {
            return defaults;
        }
        ConfigurationSection section = config.getConfigurationSection("name-color");
        if (section == null || !Set.of("fallback", "palette").containsAll(section.getKeys(false))) {
            throw new IllegalArgumentException("name-color requires a section with fallback and/or palette.");
        }
        var fallback = NameColorUtil.parse(ConfigValues.text(section, "fallback", "white"));
        if (!section.contains("palette")) {
            return new NameColorSettings(fallback, defaults.palette());
        }
        ConfigurationSection palette = section.getConfigurationSection("palette");
        if (palette == null) {
            throw new IllegalArgumentException("name-color.palette must be a section (use {} for no custom colors).");
        }
        Map<String, NameColorOption> options = new LinkedHashMap<>();
        for (String id : palette.getKeys(false)) {
            ConfigurationSection option = palette.getConfigurationSection(id);
            if (!TagDefinition.isValidId(id) || option == null
                    || !Set.of("name", "color", "icon").containsAll(option.getKeys(false))) {
                throw new IllegalArgumentException("Invalid name color option: " + id);
            }
            Material icon = Material.matchMaterial(ConfigValues.text(option, "icon", "WHITE_DYE"));
            options.put(id, new NameColorOption(id, ConfigValues.text(option, "name", id),
                    NameColorUtil.parse(ConfigValues.text(option, "color", null)), icon));
        }
        return new NameColorSettings(fallback, options);
    }

    private static AttributeSettings loadAttributes(YamlConfiguration config) {
        AttributeRefreshMode mode = AttributeRefreshMode.parse(ConfigValues.text(config, "attribute-refresh-mode", "hybrid"));
        long refreshTicks = ConfigValues.integer(config, "attribute-refresh-interval-ticks", 300, 1, 72_000);
        ConfigurationSection eventConfig = config.getConfigurationSection("attribute-event-refresh");
        if (config.contains("attribute-event-refresh") && (eventConfig == null
                || !Set.of("equipment", "potion", "sprint", "game-mode", "world-change").containsAll(eventConfig.getKeys(false)))) {
            throw new IllegalArgumentException("Invalid attribute-event-refresh section.");
        }
        Set<AttributeRefreshTrigger> events = EnumSet.noneOf(AttributeRefreshTrigger.class);
        for (AttributeRefreshTrigger trigger : AttributeRefreshTrigger.values()) {
            if (eventConfig == null || ConfigValues.bool(eventConfig, trigger.key(), true)) {
                events.add(trigger);
            }
        }
        return new AttributeSettings(mode, refreshTicks, events, loadAttributeLimits(config));
    }

    private static Map<NamespacedKey, AttributeLimit> loadAttributeLimits(ConfigurationSection config) {
        Map<NamespacedKey, AttributeLimit> limits = new HashMap<>();
        // Older config files receive the same movement cap without being overwritten.
        if (!config.contains("attribute-limits")) {
            limits.put(NamespacedKey.minecraft("movement_speed"), AttributeLimit.movementDefault());
            return limits;
        }
        ConfigurationSection section = config.getConfigurationSection("attribute-limits");
        if (section == null) {
            throw new IllegalArgumentException("attribute-limits must be a section; use {} to disable configured limits.");
        }
        Set<String> validKeys = Set.of("max-increase", "max-increase-percent", "max-decrease", "max-decrease-percent");
        for (String name : section.getKeys(false)) {
            NamespacedKey key = NamespacedKey.fromString(name);
            ConfigurationSection entry = section.getConfigurationSection(name);
            if (key == null || RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE).get(key) == null
                    || entry == null || !validKeys.containsAll(entry.getKeys(false)) || limits.containsKey(key)) {
                throw new IllegalArgumentException("Invalid or duplicate attribute limit: " + name);
            }
            limits.put(key, new AttributeLimit(limit(entry, "max-increase"), limit(entry, "max-increase-percent"),
                    limit(entry, "max-decrease"), limit(entry, "max-decrease-percent")));
        }
        return limits;
    }

    private static double limit(ConfigurationSection section, String key) {
        if (!section.contains(key)) {
            return Double.POSITIVE_INFINITY;
        }
        if (!(section.get(key) instanceof Number number) || !Double.isFinite(number.doubleValue()) || number.doubleValue() < 0) {
            throw new IllegalArgumentException("Attribute limit '" + key + "' must be a finite, non-negative number.");
        }
        return number.doubleValue();
    }
}
