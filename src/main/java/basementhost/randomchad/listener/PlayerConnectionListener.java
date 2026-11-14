package basementhost.randomchad.listener;

import basementhost.randomchad.ChadTag;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class PlayerConnectionListener implements Listener {
    private final ChadTag plugin;

    public PlayerConnectionListener(ChadTag plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.loadPlayer(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.getPlaceholderManager().remove(event.getPlayer().getUniqueId());
        plugin.getAttributeManager().remove(event.getPlayer());
        plugin.getPlayerTagManager().unload(event.getPlayer());
    }
}
