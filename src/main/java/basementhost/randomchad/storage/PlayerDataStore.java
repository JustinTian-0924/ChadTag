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
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class PlayerDataStore implements RecordStore<PlayerTagData> {
    private final Path directory;

    public PlayerDataStore(Path directory) {
        this.directory = directory;
    }

    @Override
    public PlayerTagData load(UUID playerId) throws IOException {
        Path file = file(playerId);
        if (Files.notExists(file)) {
            return PlayerTagData.empty(playerId);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (InvalidConfigurationException exception) {
            throw new IOException("Cannot read " + file + ": " + exception.getMessage(), exception);
        }
        return decode(playerId, yaml, file.toString());
    }

    static PlayerTagData read(UUID playerId, String payload, String source) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(payload);
        } catch (InvalidConfigurationException exception) {
            throw new IOException("Cannot read " + source + ": " + exception.getMessage(), exception);
        }
        return decode(playerId, yaml, source);
    }

    private static PlayerTagData decode(UUID playerId, YamlConfiguration yaml, String source) throws IOException {
        try {
            long version = ConfigValues.integer(yaml, "schema-version", -1, 1, 4);
            if (!playerId.toString().equals(ConfigValues.text(yaml, "uuid", null))) {
                throw new IllegalArgumentException("UUID does not match the player data record ID.");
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
            Map<String, Long> temporaryGrants = new HashMap<>();
            if (version >= 4 || yaml.contains("temporary-grants")) {
                ConfigurationSection section = yaml.getConfigurationSection("temporary-grants");
                if (section == null) {
                    throw new IllegalArgumentException("Player data requires a temporary-grants section.");
                }
                for (String id : section.getKeys(false)) {
                    requireId(id);
                    Object value = section.get(id);
                    if (!(value instanceof Long || value instanceof Integer) || ((Number) value).longValue() <= 0) {
                        throw new IllegalArgumentException("Temporary grant deadlines must be positive integer epoch milliseconds: " + id);
                    }
                    temporaryGrants.put(id, ((Number) value).longValue());
                }
            }
            Set<String> rechecks = Set.of();
            if (version >= 4 || yaml.contains("selection-rechecks")) {
                if (!yaml.isList("selection-rechecks")) {
                    throw new IllegalArgumentException("Player data requires a selection-rechecks list.");
                }
                rechecks = new HashSet<>(ConfigValues.texts(yaml, "selection-rechecks"));
                rechecks.forEach(PlayerDataStore::requireId);
            }
            Map<String, Long> expiryRemindersSent = new HashMap<>();
            if (yaml.contains("expiry-reminders-sent")) {
                ConfigurationSection section = yaml.getConfigurationSection("expiry-reminders-sent");
                if (section == null) {
                    throw new IllegalArgumentException("expiry-reminders-sent must be a section.");
                }
                for (String id : section.getKeys(false)) {
                    requireId(id);
                    Object value = section.get(id);
                    if (!(value instanceof Integer || value instanceof Long) || ((Number) value).longValue() <= 0) {
                        throw new IllegalArgumentException("Invalid stored expiry reminder threshold: " + id);
                    }
                    if (temporaryGrants.containsKey(id)) {
                        expiryRemindersSent.put(id, ((Number) value).longValue());
                    }
                }
            }
            Set<UUID> voucherReceipts = new HashSet<>();
            for (String receipt : ConfigValues.texts(yaml, "voucher-receipts")) {
                voucherReceipts.add(UUID.fromString(receipt));
            }
            return new PlayerTagData(playerId, lastName, grants, selections, color, chatColor, temporaryGrants, rechecks,
                    expiryRemindersSent, voucherReceipts);
        } catch (IllegalArgumentException exception) {
            // Never replace an unreadable profile with empty progress.
            throw new IOException("Cannot read " + source + ": " + exception.getMessage(), exception);
        }
    }

    @Override
    public void save(PlayerTagData data) throws IOException {
        AtomicFileWriter.write(file(data.playerId()), encode(data));
    }

    static String encode(PlayerTagData data) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema-version", 4);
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
        yaml.createSection("temporary-grants");
        data.temporaryGrants().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> yaml.set("temporary-grants." + entry.getKey(), entry.getValue()));
        yaml.set("selection-rechecks", data.selectionRechecks().stream().sorted().toList());
        data.expiryRemindersSent().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> yaml.set("expiry-reminders-sent." + entry.getKey(), entry.getValue()));
        if (!data.voucherReceipts().isEmpty()) {
            yaml.set("voucher-receipts", data.voucherReceipts().stream().map(UUID::toString).sorted().toList());
        }
        return yaml.saveToString();
    }

    private Path file(UUID playerId) {
        return directory.resolve(playerId + ".yml");
    }

    private static void requireId(String id) {
        if (!TagDefinition.isValidId(id)) {
            throw new IllegalArgumentException("Invalid stored tag ID: " + id);
        }
    }
}
