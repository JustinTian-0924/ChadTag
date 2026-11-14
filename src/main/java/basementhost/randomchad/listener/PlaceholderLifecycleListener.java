package basementhost.randomchad.listener;

import basementhost.randomchad.ChadTag;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;

public final class PlaceholderLifecycleListener implements Listener {
    private final ChadTag plugin;

    public PlaceholderLifecycleListener(ChadTag plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onEnable(PluginEnableEvent event) {
        if (event.getPlugin().getName().equalsIgnoreCase("PlaceholderAPI")) {
            plugin.connectPlaceholders();
        }
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        if (event.getPlugin().getName().equalsIgnoreCase("PlaceholderAPI")) {
            plugin.disconnectPlaceholders();
        }
    }
}
