package basementhost.randomchad.hook;

import basementhost.randomchad.ChadTag;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

import java.util.List;

// Loaded only when PlaceholderAPI is enabled. The request path reads strings, without Bukkit mutations or IO.
public final class ChadTagExpansion extends PlaceholderExpansion {
    private final PlaceholderSnapshotStore snapshots;
    private final String author;
    private final String version;

    public ChadTagExpansion(ChadTag plugin) {
        snapshots = plugin.getPlaceholderManager().snapshots();
        author = String.join(", ", plugin.getPluginMeta().getAuthors());
        version = plugin.getPluginMeta().getVersion();
    }

    @Override
    public String getIdentifier() {
        return "ctag";
    }

    @Override
    public String getAuthor() {
        return author;
    }

    @Override
    public String getVersion() {
        return version;
    }

    @Override
    public String getRequiredPlugin() {
        return "ChadTag";
    }

    @Override
    public List<String> getPlaceholders() {
        return PlaceholderSnapshotStore.parameters().stream().map(key -> "%ctag_" + key + "%").toList();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        return snapshots.resolve(player == null ? null : player.getUniqueId(), params);
    }
}
