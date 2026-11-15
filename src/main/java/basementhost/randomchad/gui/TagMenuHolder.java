package basementhost.randomchad.gui;

import basementhost.randomchad.model.TagPosition;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class TagMenuHolder implements InventoryHolder {
    public enum Screen {
        HOME, CATALOG, MODE, NAME_COLORS, CHAT_COLORS
    }

    private final UUID owner;
    private final Screen screen;
    private final TagPosition position;
    private final MenuFilter filter;
    private final int page;
    private final String tagId;
    private final Inventory inventory;
    private final Map<Integer, MenuAction> actions = new HashMap<>();

    public TagMenuHolder(UUID owner, Screen screen, TagPosition position, MenuFilter filter,
                         int page, String tagId, Component title) {
        this.owner = owner;
        this.screen = screen;
        this.position = position;
        this.filter = filter;
        this.page = page;
        this.tagId = tagId;
        inventory = Bukkit.createInventory(this, screen == Screen.MODE ? 27 : 54, title);
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public void set(int slot, ItemStack item, MenuAction action) {
        inventory.setItem(slot, item);
        if (action == null) {
            actions.remove(slot);
        } else {
            actions.put(slot, action);
        }
    }

    public MenuAction action(int slot) {
        return actions.get(slot);
    }

    public UUID owner() {
        return owner;
    }

    public Screen screen() {
        return screen;
    }

    public TagPosition position() {
        return position;
    }

    public MenuFilter filter() {
        return filter;
    }

    public int page() {
        return page;
    }

    public String tagId() {
        return tagId;
    }
}
