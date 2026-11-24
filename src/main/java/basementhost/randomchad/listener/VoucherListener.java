package basementhost.randomchad.listener;

import basementhost.randomchad.manager.VoucherManager;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

public final class VoucherListener implements Listener {
    private final VoucherManager vouchers;

    public VoucherListener(VoucherManager vouchers) {
        this.vouchers = vouchers;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteract(PlayerInteractEvent event) {
        // Paper can initially cancel air clicks because plain paper has no vanilla interaction.
        if (event.getHand() != EquipmentSlot.HAND
                || (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK)
                || event.useItemInHand() == Event.Result.DENY || !vouchers.isVoucher(event.getItem())) {
            return;
        }
        event.setCancelled(true);
        vouchers.redeem(event.getPlayer(), event.getItem());
    }
}
