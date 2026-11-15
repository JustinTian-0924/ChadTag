package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.hook.PlaceholderSnapshotStore;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.util.NameColorUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

// Formatting and permission checks happen on the server thread, outside placeholder requests.
public final class PlaceholderManager {
    private static final String RESET = "\u00a7r";
    private final ChadTag plugin;
    private final PlaceholderSnapshotStore snapshots = new PlaceholderSnapshotStore();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR).hexColors().useUnusualXRepeatedCharacterHexFormat().build();
    private final MiniMessage miniMessage = MiniMessage.miniMessage();
    private final PlainTextComponentSerializer plain = PlainTextComponentSerializer.plainText();
    private Map<String, PreparedTag> catalog = Map.of();

    public PlaceholderManager(ChadTag plugin) {
        this.plugin = plugin;
    }

    public void rebuildOnline() {
        Map<String, PreparedTag> prepared = new HashMap<>();
        for (TagDefinition tag : plugin.getTagManager().all()) {
            Component display = plugin.getLanguageManager().render(tag.display());
            String rawText = plain.serialize(display);
            if (rawText.isBlank()) {
                display = Component.empty();
                rawText = "";
            }
            prepared.put(tag.id(), new PreparedTag(tag, display, rawText.isEmpty() ? "" : legacy(display),
                    rawText.isEmpty() ? "" : miniMessage.serialize(display), rawText));
        }
        Map<UUID, Map<String, String>> players = new HashMap<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Map<String, String> snapshot = build(player, prepared);
            if (snapshot != null) {
                players.put(player.getUniqueId(), snapshot);
            }
        }
        catalog = Map.copyOf(prepared);
        snapshots.replaceAll(players);
    }

    public void refresh(Player player) {
        Map<String, String> values = build(player, catalog);
        if (values == null) {
            snapshots.remove(player.getUniqueId());
        } else {
            snapshots.publish(player.getUniqueId(), values);
        }
    }

    public void refreshOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player);
        }
    }

    private Map<String, String> build(Player player, Map<String, PreparedTag> tags) {
        PlayerTagData data = plugin.getPlayerTagManager().getCachedData(player.getUniqueId());
        if (!player.isOnline() || data == null) {
            return null;
        }
        Map<String, String> values = new HashMap<>();
        PreparedTag prefix = selected(player, data, SelectionSlot.PREFIX_DISPLAY, tags);
        PreparedTag suffix = selected(player, data, SelectionSlot.SUFFIX_DISPLAY, tags);
        putDisplay(values, "prefix", prefix, true);
        putDisplay(values, "suffix", suffix, false);
        putSource(values, "prefix_attributes", selected(player, data, SelectionSlot.PREFIX_ATTRIBUTES, tags));
        putSource(values, "suffix_attributes", selected(player, data, SelectionSlot.SUFFIX_ATTRIBUTES, tags));
        values.put("playername", player.getName());
        Component prefixText = prefix == null ? Component.empty() : prefix.component();
        Component suffixText = suffix == null ? Component.empty() : suffix.component();
        NameColorManager.EffectiveColor nameColor = plugin.getNameColorManager().resolve(player, data, prefixText);
        Component coloredName = NameColorUtil.coloredName(player.getName(), nameColor.color());
        values.put("coloredname", legacy(coloredName));
        values.put("coloredname_legacy", legacy(coloredName));
        values.put("coloredname_minimessage", miniMessage.serialize(coloredName));
        values.put("namecolor_hex", nameColor.color().asHexString());
        values.put("namecolor_legacy", NameColorUtil.legacyColor(nameColor.color()));
        values.put("namecolor_mode", nameColor.mode().key());
        values.put("namecolor_id", nameColor.colorId());
        ChatColorManager.EffectiveStyle chatColor = plugin.getChatColorManager().resolve(player, data,
                prefixText, suffixText, nameColor.color());
        values.put("chatcolor_start", chatColor.style().start());
        values.put("chatcolor_end", chatColor.style().end());
        values.put("chatcolor_mode", chatColor.mode().key());
        values.put("chatcolor_id", chatColor.colorId());
        // TAB's native nametag uses the final legacy color code; it cannot represent arbitrary RGB name colors.
        values.put("tagprefix", spaced(prefix == null ? "" : prefix.legacy(), true) + NameColorUtil.legacyColor(nameColor.color()));
        Component full = plugin.getNameColorManager().combine(player.getName(), prefixText, suffixText, nameColor.color());
        values.put("fullname", legacy(full));
        values.put("fullname_plain", plain.serialize(full));
        values.put("fullname_minimessage", miniMessage.serialize(full));
        return Map.copyOf(values);
    }

    private PreparedTag selected(Player player, PlayerTagData data, SelectionSlot slot, Map<String, PreparedTag> tags) {
        String id = data.selections().get(slot);
        PreparedTag selected = id == null ? null : tags.get(id);
        if (selected == null || selected.definition().position() != slot.position()
                || (slot.isAttributes() && !selected.definition().hasAttributes())
                || !plugin.getPlayerTagManager().isUnlocked(player, selected.definition(), data)) {
            return null;
        }
        return selected;
    }

    private void putDisplay(Map<String, String> values, String key, PreparedTag tag, boolean prefix) {
        String colored = tag == null ? "" : tag.legacy();
        String mini = tag == null ? "" : tag.miniMessage();
        values.put(key, colored);
        values.put(key + "_legacy", colored);
        values.put(key + "_plain", tag == null ? "" : tag.plain());
        values.put(key + "_minimessage", mini);
        values.put(key + "_spaced", spaced(colored, prefix));
        values.put(key + "_minimessage_spaced", spaced(mini, prefix));
        putSource(values, key, tag);
    }

    private void putSource(Map<String, String> values, String key, PreparedTag tag) {
        values.put(key + "_id", tag == null ? "" : tag.definition().id());
        values.put(key + "_name", tag == null ? "" : tag.definition().name());
    }

    private String spaced(String text, boolean prefix) {
        return text.isEmpty() ? "" : prefix ? text + " " : " " + text;
    }

    private String legacy(Component text) {
        return RESET + legacy.serialize(text) + RESET;
    }

    public PlaceholderSnapshotStore snapshots() {
        return snapshots;
    }

    public void remove(UUID playerId) {
        snapshots.remove(playerId);
    }

    public void clear() {
        catalog = Map.of();
        snapshots.clear();
    }

    private record PreparedTag(TagDefinition definition, Component component, String legacy, String miniMessage, String plain) {
    }
}
