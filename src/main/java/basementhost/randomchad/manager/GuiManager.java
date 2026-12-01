package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.gui.CatalogSort;
import basementhost.randomchad.gui.CatalogView;
import basementhost.randomchad.gui.MenuAction;
import basementhost.randomchad.gui.MenuItems;
import basementhost.randomchad.gui.TagMenuHolder;
import basementhost.randomchad.model.AttributeBonus;
import basementhost.randomchad.model.AttributeReport;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionMode;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagCategory;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.model.TagPosition;
import basementhost.randomchad.model.NameColorMode;
import basementhost.randomchad.model.NameColorOption;
import basementhost.randomchad.model.NameColorSelection;
import basementhost.randomchad.model.ChatColorMode;
import basementhost.randomchad.model.ChatColorOption;
import basementhost.randomchad.model.ChatColorSelection;
import basementhost.randomchad.util.NameColorUtil;
import basementhost.randomchad.util.TimedTagText;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.logging.Level;

public final class GuiManager {
    private static final int PAGE_SIZE = 45;
    private final ChadTag plugin;

    public GuiManager(ChadTag plugin) {
        this.plugin = plugin;
    }

    public void openHome(Player player) throws IOException {
        if (!canUse(player)) {
            return;
        }
        PlayerTagData data = players().reconcile(player);
        TagMenuHolder menu = new TagMenuHolder(player.getUniqueId(), TagMenuHolder.Screen.HOME,
                null, 0, null, text("gui.title.home"));
        fill(menu, 0, 54);
        int[] selectedSlots = {10, 12, 14, 16};
        int[] clearSlots = {19, 21, 23, 25};
        SelectionSlot[] slots = SelectionSlot.values();
        for (int index = 0; index < slots.length; index++) {
            SelectionSlot slot = slots[index];
            TagDefinition selected = plugin.getTagManager().find(data.selections().get(slot));
            Material material = selected == null ? Material.GRAY_DYE : selected.icon();
            Component name = message("gui.home.slot", Map.of(), Map.of("slot", text("common.slot." + slot.key())));
            List<Component> lore = new ArrayList<>(List.of(message("gui.home.selected", Map.of(), Map.of("name", selectedName(data, slot))),
                    text("gui.home.slot-hint")));
            lore.addAll(TimedTagText.details(plugin.getLanguageManager(), data, data.selections().get(slot)));
            menu.set(selectedSlots[index], MenuItems.create(material, name, lore, selected != null), MenuAction.browse(slot.position()));
            Component clearName = message("gui.home.clear", Map.of(), Map.of("slot", text("common.slot." + slot.key())));
            menu.set(clearSlots[index], MenuItems.create(selected == null ? Material.GRAY_DYE : Material.RED_DYE,
                    clearName, List.of(text(selected == null ? "gui.home.nothing-to-clear" : "gui.home.clear-hint")), false),
                    selected == null ? null : MenuAction.clear(slot));
        }
        menu.set(22, item(Material.BLAZE_POWDER, "gui.home.attributes", attributeSummary(player)), null);
        menu.set(29, browseItem(player, data, TagPosition.PREFIX), MenuAction.browse(TagPosition.PREFIX));
        menu.set(33, browseItem(player, data, TagPosition.SUFFIX), MenuAction.browse(TagPosition.SUFFIX));
        menu.set(31, item(Material.PAPER, "gui.preview", List.of(preview(player, data), text("gui.preview-hint"))), null);
        menu.set(45, item(Material.CLOCK, "gui.refresh", List.of(text("gui.refresh-hint"))), MenuAction.navigate(MenuAction.Type.REFRESH));
        menu.set(49, item(Material.BARRIER, "gui.close", List.of()), MenuAction.navigate(MenuAction.Type.CLOSE));
        menu.set(51, item(Material.WRITABLE_BOOK, "gui.chatcolor.open", List.of(text("gui.chatcolor.open-hint"))),
                MenuAction.navigate(MenuAction.Type.CHAT_COLORS));
        menu.set(53, item(Material.PAINTING, "gui.namecolor.open", List.of(text("gui.namecolor.open-hint"))),
                MenuAction.navigate(MenuAction.Type.NAME_COLORS));
        player.openInventory(menu.getInventory());
    }

    public void openChatColors(Player player) throws IOException {
        openChatColors(player, 0);
    }

    private void openChatColors(Player player, int requestedPage) throws IOException {
        if (!canUse(player)) {
            return;
        }
        PlayerTagData data = players().reconcile(player);
        ChatColorManager colors = plugin.getChatColorManager();
        var effective = colors.resolve(player, data);
        List<ChatColorOption> options = new ArrayList<>(colors.settings().palette().values());
        int pages = Math.max(1, (options.size() + 26) / 27);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        TagMenuHolder menu = new TagMenuHolder(player.getUniqueId(), TagMenuHolder.Screen.CHAT_COLORS,
                null, page, null, message("gui.chatcolor.title",
                Map.of("page", Integer.toString(page + 1), "pages", Integer.toString(pages)), Map.of()));
        fill(menu, 0, 54);
        menu.set(4, item(Material.PAPER, "gui.chatcolor.preview", List.of(
                message("gui.chatcolor.current-mode", Map.of(), Map.of("mode", text("gui.chatcolor.mode." + effective.mode().key()))),
                effective.style().apply(text("gui.chatcolor.sample")))), null);
        ChatColorMode[] modes = {ChatColorMode.DEFAULT, ChatColorMode.NAME, ChatColorMode.PREFIX, ChatColorMode.SUFFIX, ChatColorMode.CUSTOM};
        int[] slots = {9, 11, 13, 15, 17};
        Material[] icons = {Material.WHITE_DYE, Material.NAME_TAG, Material.SHIELD, Material.PAPER, Material.PAINTING};
        ChatColorOption remembered = rememberedChatColor(player, data);
        for (int index = 0; index < modes.length; index++) {
            ChatColorMode mode = modes[index];
            boolean allowed = mode == ChatColorMode.CUSTOM ? remembered != null
                    : players().canUseChatColor(player, data.chatColor().withMode(mode));
            List<Component> lore = new ArrayList<>();
            lore.add(text("gui.chatcolor.hint." + mode.key()));
            if (mode == ChatColorMode.CUSTOM && remembered != null) {
                lore.add(message("gui.chatcolor.saved", Map.of("name", remembered.name()), Map.of()));
            }
            if (!allowed) {
                lore.add(text(options.isEmpty() && mode == ChatColorMode.CUSTOM ? "gui.chatcolor.empty" : "gui.chatcolor.locked"));
            }
            menu.set(slots[index], MenuItems.create(allowed ? icons[index] : Material.GRAY_DYE,
                    text("gui.chatcolor.mode." + mode.key()), lore, effective.mode() == mode),
                    allowed ? MenuAction.chatMode(mode) : null);
        }
        int start = page * 27;
        for (int index = start; index < Math.min(start + 27, options.size()); index++) {
            ChatColorOption option = options.get(index);
            boolean allowed = players().canUseChatColor(player, new ChatColorSelection(ChatColorMode.CUSTOM, option.id()));
            List<Component> lore = new ArrayList<>();
            lore.add(text(option.style().gradient() ? "gui.chatcolor.type.gradient" : "gui.chatcolor.type.solid"));
            lore.add(option.style().apply(text("gui.chatcolor.sample")));
            if (option.id().equals(data.chatColor().colorId())) {
                lore.add(text("gui.chatcolor.saved-mark"));
            }
            lore.add(text(allowed ? "gui.chatcolor.pick" : "gui.chatcolor.locked"));
            if (!allowed && !option.unlockHint().isBlank()) {
                lore.add(message("gui.chatcolor.unlock-hint", Map.of("hint", option.unlockHint()), Map.of()));
            }
            menu.set(18 + index - start, MenuItems.create(option.icon(), Component.text(option.name(), NamedTextColor.GOLD), lore,
                    effective.mode() == ChatColorMode.CUSTOM && option.id().equals(effective.colorId())),
                    allowed ? MenuAction.chatColor(option.id()) : null);
        }
        if (options.isEmpty()) {
            menu.set(31, item(Material.GRAY_DYE, "gui.chatcolor.empty", List.of(text("gui.chatcolor.hint.default"))), null);
        }
        menu.set(45, item(page == 0 ? Material.GRAY_DYE : Material.ARROW, "gui.previous", List.of()),
                page == 0 ? null : MenuAction.navigate(MenuAction.Type.PREVIOUS));
        menu.set(46, item(Material.OAK_DOOR, "gui.home-button", List.of()), MenuAction.navigate(MenuAction.Type.HOME));
        menu.set(49, item(Material.CLOCK, "gui.refresh", List.of(text("gui.refresh-hint"))), MenuAction.navigate(MenuAction.Type.REFRESH));
        menu.set(52, item(page + 1 >= pages ? Material.GRAY_DYE : Material.ARROW, "gui.next", List.of()),
                page + 1 >= pages ? null : MenuAction.navigate(MenuAction.Type.NEXT));
        menu.set(53, item(Material.BARRIER, "gui.close", List.of()), MenuAction.navigate(MenuAction.Type.CLOSE));
        player.openInventory(menu.getInventory());
    }

    private ChatColorOption rememberedChatColor(Player player, PlayerTagData data) {
        var palette = plugin.getChatColorManager().settings().palette();
        ChatColorOption saved = data.chatColor().colorId() == null ? null : palette.get(data.chatColor().colorId());
        if (saved != null && players().canUseChatColor(player, new ChatColorSelection(ChatColorMode.CUSTOM, saved.id()))) {
            return saved;
        }
        return palette.values().stream().filter(option -> players().canUseChatColor(player,
                new ChatColorSelection(ChatColorMode.CUSTOM, option.id()))).findFirst().orElse(null);
    }

    private void setChatColor(Player player, TagMenuHolder menu, MenuAction action) throws IOException {
        PlayerTagData data = players().reconcile(player);
        ChatColorSelection selection;
        if (action.type() == MenuAction.Type.CHAT_PICK) {
            selection = new ChatColorSelection(ChatColorMode.CUSTOM, action.id());
        } else {
            ChatColorMode mode = ChatColorMode.parse(action.id());
            if (mode == ChatColorMode.CUSTOM) {
                ChatColorOption option = rememberedChatColor(player, data);
                if (option == null) {
                    throw new IllegalArgumentException("chat-color-locked");
                }
                selection = new ChatColorSelection(mode, option.id());
            } else {
                selection = data.chatColor().withMode(mode);
            }
        }
        finishChange(player, menu, players().setChatColor(player, selection), text("gui.chatcolor.applied"),
                () -> openChatColors(player, menu.page()));
    }

    public void openNameColors(Player player) throws IOException {
        openNameColors(player, 0);
    }

    private void openNameColors(Player player, int requestedPage) throws IOException {
        if (!canUse(player)) {
            return;
        }
        PlayerTagData data = players().reconcile(player);
        NameColorManager colors = plugin.getNameColorManager();
        List<NameColorOption> options = new ArrayList<>(colors.settings().palette().values());
        int pages = Math.max(1, (options.size() + 26) / 27);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        TagMenuHolder menu = new TagMenuHolder(player.getUniqueId(), TagMenuHolder.Screen.NAME_COLORS,
                null, page, null, message("gui.namecolor.title",
                Map.of("page", Integer.toString(page + 1), "pages", Integer.toString(pages)), Map.of()));
        fill(menu, 0, 54);
        NameColorManager.EffectiveColor effective = colors.resolve(player, data, colors.display(data, SelectionSlot.PREFIX_DISPLAY));
        boolean permitted = player.hasPermission(PlayerTagManager.CUSTOM_NAME_COLOR_PERMISSION);
        menu.set(10, MenuItems.create(Material.NAME_TAG, text("gui.namecolor.prefix"),
                List.of(text("gui.namecolor.prefix-hint")), effective.mode() == NameColorMode.PREFIX),
                MenuAction.navigate(MenuAction.Type.COLOR_PREFIX));
        menu.set(13, MenuItems.create(Material.PAPER, NameColorUtil.coloredName(player.getName(), effective.color()), List.of(
                message("gui.namecolor.current-mode", Map.of(), Map.of("mode", text("gui.namecolor.mode." + effective.mode().key()))),
                preview(player, data)), false), null);
        NameColorOption remembered = rememberedColor(data);
        List<Component> customLore = new ArrayList<>();
        customLore.add(text("gui.namecolor.custom-hint"));
        if (remembered != null) {
            customLore.add(message("gui.namecolor.saved", Map.of("name", remembered.name()), Map.of()));
        }
        if (!permitted) {
            customLore.add(text("gui.namecolor.locked"));
        } else if (options.isEmpty()) {
            customLore.add(text("gui.namecolor.empty"));
        }
        boolean canChoose = permitted && !options.isEmpty();
        menu.set(16, MenuItems.create(canChoose ? Material.PAINTING : Material.GRAY_DYE, text("gui.namecolor.custom"),
                customLore, effective.mode() == NameColorMode.CUSTOM),
                canChoose ? MenuAction.navigate(MenuAction.Type.COLOR_CUSTOM) : null);
        int start = page * 27;
        for (int index = start; index < Math.min(start + 27, options.size()); index++) {
            NameColorOption option = options.get(index);
            List<Component> lore = new ArrayList<>();
            lore.add(NameColorUtil.coloredName(player.getName(), option.color()));
            if (option.id().equals(data.nameColor().colorId())) {
                lore.add(text("gui.namecolor.saved-mark"));
            }
            lore.add(text(permitted ? "gui.namecolor.pick" : "gui.namecolor.locked"));
            menu.set(18 + index - start, MenuItems.create(option.icon(), Component.text(option.name(), NamedTextColor.GOLD), lore,
                    effective.mode() == NameColorMode.CUSTOM && option.id().equals(effective.colorId())),
                    permitted ? MenuAction.color(option.id()) : null);
        }
        if (options.isEmpty()) {
            menu.set(31, item(Material.GRAY_DYE, "gui.namecolor.empty", List.of(text("gui.namecolor.prefix-hint"))), null);
        }
        menu.set(45, item(page == 0 ? Material.GRAY_DYE : Material.ARROW, "gui.previous", List.of()),
                page == 0 ? null : MenuAction.navigate(MenuAction.Type.PREVIOUS));
        menu.set(46, item(Material.OAK_DOOR, "gui.home-button", List.of()), MenuAction.navigate(MenuAction.Type.HOME));
        menu.set(49, item(Material.CLOCK, "gui.refresh", List.of(text("gui.refresh-hint"))), MenuAction.navigate(MenuAction.Type.REFRESH));
        menu.set(52, item(page + 1 >= pages ? Material.GRAY_DYE : Material.ARROW, "gui.next", List.of()),
                page + 1 >= pages ? null : MenuAction.navigate(MenuAction.Type.NEXT));
        menu.set(53, item(Material.BARRIER, "gui.close", List.of()), MenuAction.navigate(MenuAction.Type.CLOSE));
        player.openInventory(menu.getInventory());
    }

    private NameColorOption rememberedColor(PlayerTagData data) {
        Map<String, NameColorOption> palette = plugin.getNameColorManager().settings().palette();
        NameColorOption remembered = data.nameColor().colorId() == null ? null : palette.get(data.nameColor().colorId());
        if (remembered != null) {
            return remembered;
        }
        return palette.containsKey("white") ? palette.get("white") : palette.values().stream().findFirst().orElse(null);
    }

    private void setNameColor(Player player, TagMenuHolder menu, MenuAction action) throws IOException {
        PlayerTagData data = players().reconcile(player);
        NameColorSelection selection;
        if (action.type() == MenuAction.Type.COLOR_PREFIX) {
            selection = data.nameColor().followPrefix();
        } else {
            NameColorOption option = action.type() == MenuAction.Type.COLOR_PICK
                    ? plugin.getNameColorManager().settings().palette().get(action.id()) : rememberedColor(data);
            if (option == null) {
                throw new IllegalArgumentException("name-color-unavailable");
            }
            selection = new NameColorSelection(NameColorMode.CUSTOM, option.id());
        }
        finishChange(player, menu, players().setNameColor(player, selection), text("gui.namecolor.applied"),
                () -> openNameColors(player, menu.page()));
    }

    public void openCatalog(Player player, TagPosition position) throws IOException {
        openCatalog(player, CatalogView.initial(position));
    }

    private void openCatalog(Player player, CatalogView view) throws IOException {
        if (!canUse(player)) {
            return;
        }
        PlayerTagData data = players().reconcile(player);
        TagPosition position = view.position();
        List<CatalogEntry> entries = new ArrayList<>();
        for (TagDefinition tag : plugin.getTagManager().all()) {
            if (!tag.enabled() || tag.position() != position || !view.includesCategory(tag.category())) {
                continue;
            }
            boolean unlocked = players().isUnlocked(player, tag, data);
            if (view.filter().accepts(unlocked)) {
                int status = unlocked ? (data.selections().containsValue(tag.id()) ? 0 : 1) : 2;
                entries.add(new CatalogEntry(tag, status));
            }
        }
        if (view.sort() == CatalogSort.STATUS) {
            entries.sort(Comparator.comparingInt(CatalogEntry::status));
        }
        int pages = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(view.page(), pages - 1));
        Component title = message("gui.title.catalog", Map.of("page", Integer.toString(page + 1), "pages", Integer.toString(pages)),
                Map.of("position", text("common.position." + position.key())));
        TagMenuHolder menu = new TagMenuHolder(player.getUniqueId(), TagMenuHolder.Screen.CATALOG,
                view.withPage(page), page, null, title);
        fill(menu, 45, 54);
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(start + PAGE_SIZE, entries.size()); index++) {
            TagDefinition tag = entries.get(index).tag();
            menu.set(index - start, tagItem(player, data, tag, true), MenuAction.choose(tag.id()));
        }
        if (entries.isEmpty()) {
            menu.set(22, item(Material.GLASS_BOTTLE, "gui.catalog.empty", List.of(text("gui.catalog.empty-hint"))), null);
        }
        menu.set(45, item(page == 0 ? Material.GRAY_DYE : Material.ARROW, "gui.previous", List.of()),
                page == 0 ? null : MenuAction.navigate(MenuAction.Type.PREVIOUS));
        menu.set(46, item(Material.OAK_DOOR, "gui.home-button", List.of()), MenuAction.navigate(MenuAction.Type.HOME));
        Component filterName = message("gui.catalog.filter", Map.of(), Map.of("filter", text("gui.filter." + view.filter().key())));
        Component filterHint = message("gui.catalog.filter-next", Map.of(), Map.of("filter", text("gui.filter." + view.filter().next().key())));
        menu.set(47, MenuItems.create(Material.HOPPER, filterName, List.of(filterHint), false), MenuAction.navigate(MenuAction.Type.FILTER));
        TagPosition other = position == TagPosition.PREFIX ? TagPosition.SUFFIX : TagPosition.PREFIX;
        Component switchName = message("gui.catalog.switch", Map.of(), Map.of("position", text("common.position." + other.key())));
        menu.set(48, MenuItems.create(Material.COMPASS, switchName, List.of(), false), MenuAction.browse(other));
        menu.set(49, item(Material.BOOK, "gui.catalog.current", List.of(
                message("gui.mode.current-display", Map.of(), Map.of("name", selectedName(data, displaySlot(position)))),
                message("gui.mode.current-attributes", Map.of(), Map.of("name", selectedName(data, attributeSlot(position)))),
                preview(player, data))), null);
        menu.set(50, item(Material.CLOCK, "gui.refresh", List.of(text("gui.refresh-hint"))), MenuAction.navigate(MenuAction.Type.REFRESH));
        menu.set(51, item(Material.BOOKSHELF, "gui.categories.open", List.of(
                message("common.category.label", Map.of(), Map.of("category", categoryLabel(view.categoryId()))),
                message("gui.categories.current-sort", Map.of(), Map.of("sort", text("gui.sort." + view.sort().key()))))),
                MenuAction.navigate(MenuAction.Type.CATEGORIES));
        menu.set(52, item(page + 1 >= pages ? Material.GRAY_DYE : Material.ARROW, "gui.next", List.of()),
                page + 1 >= pages ? null : MenuAction.navigate(MenuAction.Type.NEXT));
        menu.set(53, item(Material.BARRIER, "gui.close", List.of()), MenuAction.navigate(MenuAction.Type.CLOSE));
        player.openInventory(menu.getInventory());
    }

    private record CatalogEntry(TagDefinition tag, int status) {
    }

    private void openCategories(Player player, CatalogView view, int requestedPage) {
        if (!canUse(player)) {
            return;
        }
        Set<String> available = new HashSet<>();
        for (TagDefinition tag : plugin.getTagManager().all()) {
            if (tag.enabled() && tag.position() == view.position()) {
                available.add(tag.category());
            }
        }
        List<TagCategory> categories = plugin.getTagManager().categories().stream()
                .filter(category -> available.contains(category.id())).toList();
        int pages = Math.max(1, (categories.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        Component title = message("gui.title.categories", Map.of("page", Integer.toString(page + 1), "pages", Integer.toString(pages)),
                Map.of("position", text("common.position." + view.position().key())));
        TagMenuHolder menu = new TagMenuHolder(player.getUniqueId(), TagMenuHolder.Screen.CATEGORIES, view, page, null, title);
        fill(menu, 45, 54);
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(start + PAGE_SIZE, categories.size()); index++) {
            TagCategory category = categories.get(index);
            addCategoryButton(menu, index - start, category.icon(), category.id());
        }
        if (categories.isEmpty()) {
            menu.set(22, item(Material.GLASS_BOTTLE, "gui.categories.empty", List.of()), null);
        }
        menu.set(45, item(page == 0 ? Material.GRAY_DYE : Material.ARROW, "gui.previous", List.of()),
                page == 0 ? null : MenuAction.navigate(MenuAction.Type.PREVIOUS));
        menu.set(46, item(Material.ARROW, "gui.back", List.of()), MenuAction.navigate(MenuAction.Type.BACK));
        addCategoryButton(menu, 47, Material.BOOKSHELF, null);
        if (available.contains("")) {
            addCategoryButton(menu, 48, Material.PAPER, "");
        }
        Component sortName = message("gui.categories.current-sort", Map.of(), Map.of("sort", text("gui.sort." + view.sort().key())));
        Component sortHint = message("gui.categories.next-sort", Map.of(), Map.of("sort", text("gui.sort." + view.sort().next().key())));
        menu.set(49, MenuItems.create(Material.COMPARATOR, sortName, List.of(sortHint), false), MenuAction.navigate(MenuAction.Type.SORT));
        menu.set(52, item(page + 1 >= pages ? Material.GRAY_DYE : Material.ARROW, "gui.next", List.of()),
                page + 1 >= pages ? null : MenuAction.navigate(MenuAction.Type.NEXT));
        menu.set(53, item(Material.BARRIER, "gui.close", List.of()), MenuAction.navigate(MenuAction.Type.CLOSE));
        player.openInventory(menu.getInventory());
    }

    private void addCategoryButton(TagMenuHolder menu, int slot, Material icon, String id) {
        menu.set(slot, MenuItems.create(icon, categoryLabel(id), List.of(text("gui.categories.choose")),
                Objects.equals(id, menu.catalog().categoryId())), MenuAction.category(id));
    }

    private Component categoryLabel(String id) {
        if (id == null) {
            return text("gui.categories.all");
        }
        TagCategory category = plugin.getTagManager().category(id);
        return category == null ? text("common.category.uncategorized") : Component.text(category.name(), NamedTextColor.GOLD);
    }

    private void openMode(Player player, TagMenuHolder origin, String id) throws IOException {
        if (!canUse(player)) {
            return;
        }
        PlayerTagData data = players().reconcile(player);
        TagDefinition tag = availableTag(player, data, origin.catalog().position(), id);
        if (tag == null) {
            openCatalog(player, origin.catalog());
            return;
        }
        TagMenuHolder menu = new TagMenuHolder(player.getUniqueId(), TagMenuHolder.Screen.MODE,
                origin.catalog(), 0, id,
                message("gui.title.mode", Map.of("name", tag.name()), Map.of()));
        fill(menu, 0, 27);
        menu.set(4, tagItem(player, data, tag, false), null);
        SelectionMode[] modes = SelectionMode.values();
        int[] slots = {11, 13, 15};
        Material[] materials = {Material.LIME_DYE, Material.BLAZE_POWDER, Material.NETHER_STAR};
        for (int index = 0; index < modes.length; index++) {
            SelectionMode mode = modes[index];
            boolean enabled = !mode.includesAttributes() || tag.hasAttributes();
            Component name = message("gui.mode.option", Map.of(), Map.of("mode", text("common.mode." + mode.key())));
            List<Component> lore = new ArrayList<>();
            lore.add(text("gui.mode." + mode.key() + "-description"));
            if (enabled) {
                PlayerTagData after = data.withSelection(tag.position(), mode, tag.id());
                lore.add(message("gui.mode.current-display", Map.of(), Map.of("name", selectedName(data, displaySlot(tag.position())))));
                lore.add(message("gui.mode.current-attributes", Map.of(), Map.of("name", selectedName(data, attributeSlot(tag.position())))));
                lore.add(Component.empty());
                lore.add(message("gui.mode.next-display", Map.of(), Map.of("name", selectedName(after, displaySlot(tag.position())))));
                lore.add(message("gui.mode.next-attributes", Map.of(), Map.of("name", selectedName(after, attributeSlot(tag.position())))));
                lore.add(text("gui.mode.confirm"));
            } else {
                lore.add(text("gui.mode.no-attributes"));
            }
            menu.set(slots[index], MenuItems.create(enabled ? materials[index] : Material.GRAY_DYE, name, lore, false),
                    enabled ? MenuAction.equip(mode) : null);
        }
        menu.set(18, item(Material.OAK_DOOR, "gui.home-button", List.of()), MenuAction.navigate(MenuAction.Type.HOME));
        menu.set(22, item(Material.ARROW, "gui.back", List.of()), MenuAction.navigate(MenuAction.Type.BACK));
        menu.set(26, item(Material.BARRIER, "gui.close", List.of()), MenuAction.navigate(MenuAction.Type.CLOSE));
        player.openInventory(menu.getInventory());
    }

    // Defer data-driven redraws; never replace a menu the player has already left.
    public void requestRefresh(Player player) {
        if (!(player.getOpenInventory().getTopInventory().getHolder(false) instanceof TagMenuHolder menu)
                || !menu.owner().equals(player.getUniqueId())) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!plugin.isEnabled() || !player.isOnline()
                    || player.getOpenInventory().getTopInventory().getHolder(false) != menu) {
                return;
            }
            try {
                switch (menu.screen()) {
                    case HOME -> openHome(player);
                    case CATALOG -> openCatalog(player, menu.catalog());
                    case CATEGORIES -> openCategories(player, menu.catalog(), menu.page());
                    case MODE -> openMode(player, menu, menu.tagId());
                    case NAME_COLORS -> openNameColors(player, menu.page());
                    case CHAT_COLORS -> openChatColors(player, menu.page());
                }
            } catch (IOException exception) {
                plugin.getLogger().log(Level.SEVERE, "Could not refresh a changed ChadTag menu.", exception);
                player.sendMessage(text("command.storage-error"));
                player.closeInventory();
            }
        });
    }

    // The listener calls this on the next tick. An old/closed inventory cannot submit an action.
    public void handleClick(Player player, TagMenuHolder menu, int slot) {
        if (!plugin.isEnabled() || !player.isOnline() || !menu.owner().equals(player.getUniqueId())
                || player.getOpenInventory().getTopInventory().getHolder(false) != menu || !canUse(player)) {
            return;
        }
        MenuAction action = menu.action(slot);
        if (action == null) {
            return;
        }
        try {
            switch (action.type()) {
                case HOME -> openHome(player);
                case BROWSE -> openCatalog(player, menu.catalog() == null ? CatalogView.initial(action.position())
                        : menu.catalog().withPosition(action.position()));
                case CATEGORIES -> openCategories(player, menu.catalog(), 0);
                case CATEGORY -> openCatalog(player, menu.catalog().withCategory(action.id()));
                case SORT -> openCatalog(player, menu.catalog().withNextSort());
                case OPEN_MODE -> openMode(player, menu, action.id());
                case EQUIP -> equip(player, menu, action.mode());
                case CLEAR -> finishChange(player, menu, players().clear(player, action.position(), action.mode()),
                        text("command.cleared"), () -> openHome(player));
                case PREVIOUS, NEXT -> {
                    int page = menu.page() + (action.type() == MenuAction.Type.PREVIOUS ? -1 : 1);
                    if (menu.screen() == TagMenuHolder.Screen.NAME_COLORS) {
                        openNameColors(player, page);
                    } else if (menu.screen() == TagMenuHolder.Screen.CHAT_COLORS) {
                        openChatColors(player, page);
                    } else if (menu.screen() == TagMenuHolder.Screen.CATEGORIES) {
                        openCategories(player, menu.catalog(), page);
                    } else {
                        openCatalog(player, menu.catalog().withPage(page));
                    }
                }
                case FILTER -> openCatalog(player, menu.catalog().withNextFilter());
                case BACK -> openCatalog(player, menu.catalog());
                case REFRESH -> {
                    if (menu.screen() == TagMenuHolder.Screen.HOME) {
                        openHome(player);
                    } else if (menu.screen() == TagMenuHolder.Screen.NAME_COLORS) {
                        openNameColors(player, menu.page());
                    } else if (menu.screen() == TagMenuHolder.Screen.CHAT_COLORS) {
                        openChatColors(player, menu.page());
                    } else {
                        openCatalog(player, menu.catalog());
                    }
                }
                case CLOSE -> player.closeInventory();
                case NAME_COLORS -> openNameColors(player);
                case COLOR_PREFIX, COLOR_CUSTOM, COLOR_PICK -> setNameColor(player, menu, action);
                case CHAT_COLORS -> openChatColors(player);
                case CHAT_MODE, CHAT_PICK -> setChatColor(player, menu, action);
            }
        } catch (IOException | IllegalArgumentException exception) {
            menuFailure(player, menu, exception);
        }
    }

    private void equip(Player player, TagMenuHolder menu, SelectionMode mode) throws IOException {
        PlayerTagData data = players().reconcile(player);
        TagDefinition tag = availableTag(player, data, menu.catalog().position(), menu.tagId());
        if (tag == null) {
            openCatalog(player, menu.catalog());
            return;
        }
        Component applied = message("command.equipped", Map.of("id", tag.id(), "name", tag.name()),
                Map.of("mode", text("common.mode." + mode.key())));
        finishChange(player, menu, players().equip(player, tag, mode), applied, () -> openCatalog(player, menu.catalog()));
    }

    private void finishChange(Player player, TagMenuHolder menu, CompletableFuture<Void> request,
                              Component message, MenuRefresh refresh) {
        request.whenComplete((ignored, error) -> {
            if (!player.isOnline()) {
                return;
            }
            if (error != null) {
                menuFailure(player, menu, error instanceof CompletionException ? error.getCause() : error);
                return;
            }
            player.sendMessage(message);
            if (player.getOpenInventory().getTopInventory().getHolder(false) == menu) {
                try {
                    refresh.open();
                } catch (IOException exception) {
                    menuFailure(player, menu, exception);
                }
            }
        });
    }

    private void menuFailure(Player player, TagMenuHolder menu, Throwable exception) {
        if (exception instanceof IOException) {
            if (!players().usesMariaDb()) {
                plugin.getLogger().log(Level.SEVERE, "Could not read/save ChadTag menu data for " + player.getUniqueId(), exception);
            }
            player.sendMessage(text(players().usesMariaDb() ? "command.shared-profile-unavailable" : "command.storage-error"));
        } else {
            // A time-limited permission may change between rendering and confirmation.
            String key = switch (String.valueOf(exception.getMessage())) {
                case "locked", "no-attributes" -> "command." + exception.getMessage();
                case "name-color-locked" -> "gui.namecolor.locked";
                case "name-color-unavailable" -> "gui.namecolor.empty";
                case "chat-color-locked" -> "gui.chatcolor.locked";
                default -> "gui.action-error";
            };
            player.sendMessage(text(key));
        }
        if (player.getOpenInventory().getTopInventory().getHolder(false) == menu) {
            player.closeInventory();
        }
    }

    @FunctionalInterface
    private interface MenuRefresh {
        void open() throws IOException;
    }

    private TagDefinition availableTag(Player player, PlayerTagData data, TagPosition position, String id) {
        TagDefinition tag = plugin.getTagManager().find(id);
        if (tag == null || tag.position() != position || !players().isUnlocked(player, tag, data)) {
            player.sendMessage(text("command.locked"));
            if (tag != null && !tag.unlockHint().isBlank()) {
                player.sendMessage(message("command.unlock-hint", Map.of("hint", tag.unlockHint()), Map.of()));
            }
            return null;
        }
        return tag;
    }

    private ItemStack tagItem(Player player, PlayerTagData data, TagDefinition tag, boolean chooseHint) {
        List<Component> lore = new ArrayList<>();
        lore.add(message("gui.tag.preview", Map.of(), Map.of("display", plugin.getLanguageManager().render(tag.display()))));
        lore.add(message("common.category.label", Map.of(), Map.of("category", categoryLabel(tag.category()))));
        for (String line : tag.description()) {
            lore.add(plugin.getLanguageManager().render(line));
        }
        lore.add(message("gui.tag.state", Map.of(), Map.of("state", text("common.unlock." + players().unlockSource(player, tag, data)))));
        lore.addAll(TimedTagText.details(plugin.getLanguageManager(), data, tag.id()));
        if (!tag.unlockHint().isBlank()) {
            lore.add(message("gui.tag.unlock", Map.of("hint", tag.unlockHint()), Map.of()));
        }
        if (tag.hasAttributes()) {
            lore.add(text("gui.tag.attributes"));
            for (AttributeBonus bonus : tag.attributes()) {
                String value = (bonus.value() > 0 ? "+" : "") + number(bonus.value());
                lore.add(message("gui.bonus." + bonus.mode().key(), Map.of("value", value),
                        Map.of("attribute", attributeName(bonus.attribute()))));
            }
        } else {
            lore.add(text("gui.tag.cosmetic"));
        }
        boolean selected = false;
        for (SelectionSlot slot : SelectionSlot.values()) {
            if (tag.id().equals(data.selections().get(slot))) {
                selected = true;
                lore.add(message("gui.tag.selected", Map.of(), Map.of("slot", text("common.slot." + slot.key()))));
            }
        }
        if (chooseHint) {
            lore.add(text(players().isUnlocked(player, tag, data) ? "gui.tag.choose" : "gui.tag.locked"));
        }
        return MenuItems.create(tag.icon(), Component.text(tag.name(), selected ? NamedTextColor.GREEN : NamedTextColor.GOLD), lore, selected);
    }

    private ItemStack browseItem(Player player, PlayerTagData data, TagPosition position) {
        List<TagDefinition> entries = plugin.getTagManager().all().stream()
                .filter(tag -> tag.enabled() && tag.position() == position).toList();
        long unlocked = entries.stream().filter(tag -> players().isUnlocked(player, tag, data)).count();
        Component name = message("gui.home.browse", Map.of(), Map.of("position", text("common.position." + position.key())));
        Component progress = message("gui.home.progress", Map.of("unlocked", Long.toString(unlocked), "total", Integer.toString(entries.size())), Map.of());
        return MenuItems.create(position == TagPosition.PREFIX ? Material.NAME_TAG : Material.PAPER,
                name, List.of(progress, text("gui.home.browse-hint")), false);
    }

    private List<Component> attributeSummary(Player player) {
        List<Component> lore = new ArrayList<>();
        for (AttributeReport report : plugin.getAttributeManager().reports(player)) {
            lore.add(message("gui.home.attribute-entry", Map.of("applied", number(report.applied()), "result", number(report.result())),
                    Map.of("attribute", attributeName(report.attribute()),
                            "state", text("common.attribute-state." + report.state().name().toLowerCase(Locale.ROOT)))));
        }
        if (lore.isEmpty()) {
            lore.add(text("gui.home.no-attributes"));
        } else {
            long age = plugin.getAttributeManager().reportAgeSeconds(player);
            if (age >= 0) {
                lore.add(0, message("common.attribute-cache-age", Map.of("seconds", Long.toString(age)), Map.of()));
            }
        }
        return lore;
    }

    private Component attributeName(NamespacedKey key) {
        Attribute attribute = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE).get(key);
        return attribute == null ? Component.text(key.asString()) : Component.translatable(attribute.translationKey());
    }

    private Component preview(Player player, PlayerTagData data) {
        return plugin.getNameColorManager().preview(player, data);
    }

    private Component selectedName(PlayerTagData data, SelectionSlot slot) {
        TagDefinition tag = plugin.getTagManager().find(data.selections().get(slot));
        return tag == null ? text("common.none") : Component.text(tag.name());
    }

    private SelectionSlot displaySlot(TagPosition position) {
        return position == TagPosition.PREFIX ? SelectionSlot.PREFIX_DISPLAY : SelectionSlot.SUFFIX_DISPLAY;
    }

    private SelectionSlot attributeSlot(TagPosition position) {
        return position == TagPosition.PREFIX ? SelectionSlot.PREFIX_ATTRIBUTES : SelectionSlot.SUFFIX_ATTRIBUTES;
    }

    private void fill(TagMenuHolder menu, int start, int end) {
        ItemStack filler = MenuItems.create(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);
        for (int slot = start; slot < end; slot++) {
            menu.set(slot, filler, null);
        }
    }

    private ItemStack item(Material material, String name, List<Component> lore) {
        return MenuItems.create(material, text(name), lore, false);
    }

    private Component text(String key) {
        return plugin.getLanguageManager().getMessage(key);
    }

    private Component message(String key, Map<String, String> values, Map<String, Component> components) {
        return plugin.getLanguageManager().getMessage(key, values, components);
    }

    private String number(double value) {
        return Double.isFinite(value) ? BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() : "?";
    }

    private PlayerTagManager players() {
        return plugin.getPlayerTagManager();
    }

    private boolean canUse(Player player) {
        if (!player.isOnline()) {
            return false;
        }
        if (player.isDead() || !player.hasPermission("chadtag.use")) {
            player.sendMessage(text(player.isDead() ? "gui.player-unavailable" : "command.no-permission"));
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof TagMenuHolder) {
                player.closeInventory();
            }
            return false;
        }
        return true;
    }

    public void closeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof TagMenuHolder) {
                player.closeInventory();
            }
        }
    }
}
