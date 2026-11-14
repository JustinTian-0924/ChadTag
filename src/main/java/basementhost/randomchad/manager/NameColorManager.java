package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.NameColorMode;
import basementhost.randomchad.model.NameColorOption;
import basementhost.randomchad.model.NameColorSettings;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.util.NameColorUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;

public final class NameColorManager {
    private final ChadTag plugin;
    private NameColorSettings settings = NameColorSettings.defaults();

    public NameColorManager(ChadTag plugin) {
        this.plugin = plugin;
    }

    public void configure(NameColorSettings settings) {
        this.settings = settings;
    }

    public NameColorSettings settings() {
        return settings;
    }

    public EffectiveColor resolve(Player player, PlayerTagData data, Component prefix) {
        String selectedId = data.nameColor().colorId();
        NameColorOption option = selectedId == null ? null : settings.palette().get(selectedId);
        if (data.nameColor().mode() == NameColorMode.CUSTOM && option != null
                && player.hasPermission(PlayerTagManager.CUSTOM_NAME_COLOR_PERMISSION)) {
            return new EffectiveColor(NameColorMode.CUSTOM, option.id(), option.color());
        }
        return new EffectiveColor(NameColorMode.PREFIX, "", NameColorUtil.lastVisibleColor(prefix, settings.fallback()));
    }

    public Component preview(Player player, PlayerTagData data) {
        Component prefix = display(data, SelectionSlot.PREFIX_DISPLAY);
        Component suffix = display(data, SelectionSlot.SUFFIX_DISPLAY);
        return combine(player.getName(), prefix, suffix, resolve(player, data, prefix).color());
    }

    public Component display(PlayerTagData data, SelectionSlot slot) {
        TagDefinition tag = plugin.getTagManager().find(data.selections().get(slot));
        return tag == null || !tag.enabled() || tag.position() != slot.position()
                ? Component.empty() : plugin.getLanguageManager().render(tag.display());
    }

    public Component combine(String playerName, Component prefix, Component suffix, TextColor color) {
        Component result = Component.empty();
        if (!PlainTextComponentSerializer.plainText().serialize(prefix).isBlank()) {
            result = result.append(prefix).append(Component.space());
        }
        result = result.append(NameColorUtil.coloredName(playerName, color));
        if (!PlainTextComponentSerializer.plainText().serialize(suffix).isBlank()) {
            result = result.append(Component.space()).append(suffix);
        }
        return result;
    }

    public record EffectiveColor(NameColorMode mode, String colorId, TextColor color) {
    }
}
