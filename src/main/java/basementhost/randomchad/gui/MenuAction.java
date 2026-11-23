package basementhost.randomchad.gui;

import basementhost.randomchad.model.SelectionMode;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagPosition;
import basementhost.randomchad.model.ChatColorMode;

// Actions belong to server-side slots, never to client item names or lore.
public record MenuAction(Type type, TagPosition position, SelectionMode mode, String id) {
    public enum Type {
        HOME, BROWSE, OPEN_MODE, EQUIP, CLEAR, PREVIOUS, NEXT, FILTER, REFRESH, BACK, CLOSE, CATEGORIES, CATEGORY, SORT,
        NAME_COLORS, COLOR_PREFIX, COLOR_CUSTOM, COLOR_PICK, CHAT_COLORS, CHAT_MODE, CHAT_PICK
    }

    public static MenuAction navigate(Type type) {
        return new MenuAction(type, null, null, null);
    }

    public static MenuAction browse(TagPosition position) {
        return new MenuAction(Type.BROWSE, position, null, null);
    }

    public static MenuAction choose(String id) {
        return new MenuAction(Type.OPEN_MODE, null, null, id);
    }

    public static MenuAction category(String id) {
        return new MenuAction(Type.CATEGORY, null, null, id);
    }

    public static MenuAction equip(SelectionMode mode) {
        return new MenuAction(Type.EQUIP, null, mode, null);
    }

    public static MenuAction clear(SelectionSlot slot) {
        return new MenuAction(Type.CLEAR, slot.position(),
                slot.isAttributes() ? SelectionMode.ATTRIBUTES : SelectionMode.DISPLAY, null);
    }

    public static MenuAction color(String id) {
        return new MenuAction(Type.COLOR_PICK, null, null, id);
    }

    public static MenuAction chatMode(ChatColorMode mode) {
        return new MenuAction(Type.CHAT_MODE, null, null, mode.key());
    }

    public static MenuAction chatColor(String id) {
        return new MenuAction(Type.CHAT_PICK, null, null, id);
    }
}
