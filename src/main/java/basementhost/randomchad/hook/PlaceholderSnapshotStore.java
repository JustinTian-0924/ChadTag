package basementhost.randomchad.hook;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

// Main-thread writers publish immutable values; readers never touch Bukkit or player files.
public final class PlaceholderSnapshotStore {
    private static final List<String> PARAMETERS = List.of(
            "prefix", "prefix_legacy", "prefix_plain", "prefix_minimessage", "prefix_spaced", "prefix_minimessage_spaced", "prefix_id", "prefix_name",
            "suffix", "suffix_legacy", "suffix_plain", "suffix_minimessage", "suffix_spaced", "suffix_minimessage_spaced", "suffix_id", "suffix_name",
            "prefix_attributes_id", "prefix_attributes_name", "suffix_attributes_id", "suffix_attributes_name",
            "playername", "fullname", "fullname_plain", "fullname_minimessage",
            "coloredname", "coloredname_legacy", "coloredname_minimessage",
            "namecolor_hex", "namecolor_legacy", "namecolor_mode", "namecolor_id", "tagprefix",
            "chatcolor_start", "chatcolor_end", "chatcolor_mode", "chatcolor_id"
    );
    private static final Set<String> SUPPORTED = Set.copyOf(PARAMETERS);
    private volatile ConcurrentMap<UUID, Map<String, String>> players = new ConcurrentHashMap<>();

    public static List<String> parameters() {
        return PARAMETERS;
    }

    public String resolve(UUID playerId, String parameter) {
        if (parameter == null) {
            return null;
        }
        String key = parameter.toLowerCase(Locale.ROOT);
        if (!SUPPORTED.contains(key)) {
            return null;
        }
        Map<String, String> snapshot = playerId == null ? null : players.get(playerId);
        return snapshot == null ? "" : snapshot.getOrDefault(key, "");
    }

    public void publish(UUID playerId, Map<String, String> values) {
        Map<String, String> snapshot = checkedCopy(values);
        if (!snapshot.equals(players.get(playerId))) {
            players.put(playerId, snapshot);
        }
    }

    public void replaceAll(Map<UUID, Map<String, String>> values) {
        Map<UUID, Map<String, String>> prepared = new HashMap<>();
        values.forEach((id, snapshot) -> prepared.put(id, checkedCopy(snapshot)));
        players = new ConcurrentHashMap<>(prepared);
    }

    public void remove(UUID playerId) {
        players.remove(playerId);
    }

    public void clear() {
        players = new ConcurrentHashMap<>();
    }

    private Map<String, String> checkedCopy(Map<String, String> values) {
        if (!SUPPORTED.containsAll(values.keySet())) {
            throw new IllegalArgumentException("Unknown ChadTag placeholder key.");
        }
        return Map.copyOf(values);
    }
}
