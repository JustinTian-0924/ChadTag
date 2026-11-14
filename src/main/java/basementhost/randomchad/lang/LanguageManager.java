package basementhost.randomchad.lang;

import basementhost.randomchad.ChadTag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

public final class LanguageManager {
    private static final String DEFAULT_LANGUAGE = "en_us.yml";
    private final ChadTag plugin;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final Set<String> warnedMissingKeys = new HashSet<>();
    private YamlConfiguration currentLanguage = new YamlConfiguration();
    private YamlConfiguration fallbackLanguage = new YamlConfiguration();
    private String currentLanguageName = DEFAULT_LANGUAGE;

    public LanguageManager(ChadTag plugin) {
        this.plugin = plugin;
    }

    // Prepare both files before replacing the live language state.
    public void load(String configuredName) throws IOException, InvalidConfigurationException {
        for (String fileName : new String[]{DEFAULT_LANGUAGE, "zh_cn.yml"}) {
            if (!new File(plugin.getDataFolder(), "lang/" + fileName).exists()) {
                plugin.saveResource("lang/" + fileName, false);
            }
        }
        if (configuredName.isBlank() || !configuredName.matches("[a-zA-Z0-9_-]+\\.yml")) {
            throw new IllegalArgumentException("lang must be one .yml filename without directory separators.");
        }
        File directory = new File(plugin.getDataFolder(), "lang");
        YamlConfiguration nextFallback = readLanguage(new File(directory, DEFAULT_LANGUAGE));
        addBundledDefaults(nextFallback, DEFAULT_LANGUAGE);
        if (!new File(directory, configuredName).isFile()) {
            plugin.getLogger().warning("Language file '" + configuredName + "' was not found. Using " + DEFAULT_LANGUAGE + ".");
            configuredName = DEFAULT_LANGUAGE;
        }
        YamlConfiguration selected = configuredName.equals(DEFAULT_LANGUAGE)
                ? nextFallback : readLanguage(new File(directory, configuredName));
        if (selected != nextFallback) {
            addBundledDefaults(selected, configuredName);
        }
        fallbackLanguage = nextFallback;
        currentLanguage = selected;
        currentLanguageName = configuredName;
        warnedMissingKeys.clear();
    }

    public Component getMessage(String key) {
        return getMessage(key, Map.of());
    }

    public Component getMessage(String key, Map<String, String> placeholders) {
        return getMessage(key, placeholders, Map.of());
    }

    // Player names and IDs are literal text; trusted display Components use a separate input.
    public Component getMessage(String key, Map<String, String> placeholders, Map<String, Component> components) {
        String template = findTemplate(key);
        ArrayList<TagResolver> resolvers = new ArrayList<>();
        for (Map.Entry<String, String> placeholder : placeholders.entrySet()) {
            String name = placeholder.getKey().toLowerCase(Locale.ROOT);
            if (name.matches("[a-z0-9_-]+")) {
                template = template.replace("{" + placeholder.getKey() + "}", "<" + name + ">");
                resolvers.add(Placeholder.unparsed(name, placeholder.getValue()));
            }
        }
        for (Map.Entry<String, Component> placeholder : components.entrySet()) {
            String name = placeholder.getKey().toLowerCase(Locale.ROOT);
            if (name.matches("[a-z0-9_-]+")) {
                template = template.replace("{" + placeholder.getKey() + "}", "<" + name + ">");
                resolvers.add(Placeholder.component(name, placeholder.getValue()));
            }
        }
        try {
            return miniMessage.deserialize(template, resolvers.toArray(TagResolver[]::new));
        } catch (RuntimeException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not parse language key '" + key + "'.", exception);
            return Component.text(template);
        }
    }

    public Component render(String text) {
        return miniMessage.deserialize(text);
    }

    public String getCurrentLanguageName() {
        return currentLanguageName;
    }

    private String findTemplate(String key) {
        if (currentLanguage.isString(key)) {
            return currentLanguage.getString(key);
        }
        if (warnedMissingKeys.add(key)) {
            plugin.getLogger().warning("Missing language key '" + key + "' in " + currentLanguageName + "; trying English.");
        }
        return fallbackLanguage.getString(key, key);
    }

    private YamlConfiguration readLanguage(File file) throws IOException, InvalidConfigurationException {
        YamlConfiguration language = new YamlConfiguration();
        language.load(file);
        return language;
    }

    private void addBundledDefaults(YamlConfiguration language, String name) throws IOException, InvalidConfigurationException {
        // Upgrades can add messages without replacing existing administrator translations.
        InputStream resource = plugin.getResource("lang/" + name);
        if (resource == null) {
            return;
        }
        try (InputStreamReader reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
            YamlConfiguration bundled = new YamlConfiguration();
            bundled.load(reader);
            language.addDefaults(bundled);
        }
    }
}
