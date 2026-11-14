package basementhost.randomchad.listener;

import basementhost.randomchad.ChadTag;
import io.papermc.paper.event.entity.EntityEquipmentChangedEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;

public final class AttributeUpdateListener implements Listener {
    private final ChadTag plugin;

    public AttributeUpdateListener(ChadTag plugin) {
        this.plugin = plugin;
    }

    // Paper fires this after equipment modifiers and enchantments have been updated.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onEquipmentChanged(EntityEquipmentChangedEvent event) {
        if (event.getEntity() instanceof Player player) {
            plugin.getAttributeManager().refresh(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPotionChanged(EntityPotionEffectEvent event) {
        if (event.getEntity() instanceof Player player) {
            plugin.getAttributeManager().requestRefresh(player);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSprintChanged(PlayerToggleSprintEvent event) {
        plugin.getAttributeManager().requestRefresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChanged(PlayerGameModeChangeEvent event) {
        plugin.getAttributeManager().requestRefresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChanged(PlayerChangedWorldEvent event) {
        plugin.getAttributeManager().requestRefresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        plugin.getAttributeManager().remove(event.getPlayer());
        plugin.getAttributeManager().requestRefresh(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        plugin.getAttributeManager().remove(event.getEntity());
    }
}
