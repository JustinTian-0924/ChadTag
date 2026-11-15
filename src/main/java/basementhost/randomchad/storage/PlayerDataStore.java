package basementhost.randomchad.storage;

import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.model.NameColorMode;
import basementhost.randomchad.model.NameColorSelection;
import basementhost.randomchad.model.ChatColorMode;
import basementhost.randomchad.model.ChatColorSelection;
import basementhost.randomchad.util.AtomicFileWriter;
import basementhost.randomchad.util.ConfigValues;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PlayerDataStore {
    private final Path directory;

    public PlayerDataStore(Path directory) {
        this.directory = directory;
    }

    public PlayerTagData load(UUID playerId) throws IOException {
        Path file = file(playerId);
        if (Files.notExists(file)) {
            return PlayerTagData.empty(playerId);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
            long version = ConfigValues.integer(yaml, "schema-version", -1, 1, 3);
            if (!playerId.toString().equals(ConfigValues.text(yaml, "uuid", null))) {
                throw new IllegalArgumentException("UUID does not match the player data filename.");
            }
            if (!yaml.isList("grants") || !yaml.isConfigurationSection("selections")) {
                throw new IllegalArgumentException("Player data requires a grants list and a selections section.");
            }
            Set<String> grants = new HashSet<>(ConfigValues.texts(yaml, "grants"));
            for (String id : grants) {
                requireId(id);
            }
            Map<SelectionSlot, String> selections = new EnumMap<>(SelectionSlot.class);
            if (yaml.contains("selections")) {
                ConfigurationSection section = yaml.getConfigurationSection("selections");
                if (section == null) {
                    throw new IllegalArgumentException("selections must be a section.");
                }
                Set<String> recognized = new HashSet<>();
                for (SelectionSlot slot : SelectionSlot.values()) {
                    recognized.add(slot.key());
                    if (section.contains(slot.key())) {
                        String id = ConfigValues.text(section, slot.key(), null);
                        requireId(id);
                        selections.put(slot, id);
                    }
                }
                if (!recognized.containsAll(section.getKeys(false))) {
                    throw new IllegalArgumentException("Unknown selection slot; check the file version.");
                }
            }
            String lastName = yaml.contains("last-name") ? ConfigValues.text(yaml, "last-name", null) : null;
            NameColorSelection color = NameColorSelection.prefix();
            if (version >= 2 || yaml.contains("name-color")) {
                ConfigurationSection section = yaml.getConfigurationSection("name-color");
                if (section == null || !Set.of("mode", "color").containsAll(section.getKeys(false))) {
                    throw new IllegalArgumentException("Player data requires a valid name-color section.");
                }
                String colorId = section.contains("color") ? ConfigValues.text(section, "color", null) : null;
                color = new NameColorSelection(NameColorMode.parse(ConfigValues.text(section, "mode", null)), colorId);
            }
            ChatColorSelection chatColor = ChatColorSelection.defaults();
            if (version >= 3 || yaml.contains("chat-color")) {
                ConfigurationSection section = yaml.getConfigurationSection("chat-color");
                if (section == null || !Set.of("mode", "color").containsAll(section.getKeys(false))) {
                    throw new IllegalArgumentException("Player data requires a valid chat-color section.");
                }
                String colorId = section.contains("color") ? ConfigValues.text(section, "color", null) : null;
                chatColor = new ChatColorSelection(ChatColorMode.parse(ConfigValues.text(section, "mode", null)), colorId);
            }
            return new PlayerTagData(playerId, lastName, grants, selections, color, chatColor);
        } catch (InvalidConfigurationException | IllegalArgumentException exception) {
            // Never replace an unreadable profile with empty progress.
            throw new IOException("Cannot read " + file + ": " + exception.getMessage(), exception);
        }
    }

    public void save(PlayerTagData data) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema-version", 3);
        yaml.set("uuid", data.playerId().toString());
        yaml.set("last-name", data.lastName());
        yaml.set("grants", new ArrayList<>(data.grants().stream().sorted().toList()));
        yaml.createSection("selections");
        for (SelectionSlot slot : SelectionSlot.values()) {
            yaml.set("selections." + slot.key(), data.selections().get(slot));
        }
        yaml.set("name-color.mode", data.nameColor().mode().key());
        yaml.set("name-color.color", data.nameColor().colorId());
        yaml.set("chat-color.mode", data.chatColor().mode().key());
        yaml.set("chat-color.color", data.chatColor().colorId());
        AtomicFileWriter.write(file(data.playerId()), yaml.saveToString());
    }

    private Path file(UUID playerId) {
        return directory.resolve(playerId + ".yml");
    }

    private void requireId(String id) {
        if (!TagDefinition.isValidId(id)) {
            throw new IllegalArgumentException("Invalid stored tag ID: " + id);
        }
    }
}
