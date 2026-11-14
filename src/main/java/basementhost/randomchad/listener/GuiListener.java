package basementhost.randomchad.listener;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.gui.TagMenuHolder;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;

public final class GuiListener implements Listener {
    private final ChadTag plugin;

    public GuiListener(ChadTag plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof TagMenuHolder menu)) {
            return;
        }
        // Cancel bottom-inventory clicks too: shift, number keys, offhand, drops and double-click collection.
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player) || !menu.owner().equals(player.getUniqueId())
                || (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT)) {
            return;
        }
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= menu.getInventory().getSize() || menu.action(slot) == null) {
            return;
        }
        // Opening or closing inventories inside InventoryClickEvent is unsafe.
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getGuiManager().handleClick(player, menu, slot));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof TagMenuHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        if (event.getInventory().getHolder(false) instanceof TagMenuHolder menu
                && (!menu.owner().equals(event.getPlayer().getUniqueId()) || !event.getPlayer().hasPermission("chadtag.use"))) {
            event.setCancelled(true);
        }
    }
}
