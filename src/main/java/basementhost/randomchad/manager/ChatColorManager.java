package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.ChatColorMode;
import basementhost.randomchad.model.ChatColorOption;
import basementhost.randomchad.model.ChatColorSettings;
import basementhost.randomchad.model.ChatColorStyle;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.util.ChatColorUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class ChatColorManager {
    private final ChadTag plugin;
    private final Map<String, Permission> ownedPermissions = new HashMap<>();
    private ChatColorSettings settings = ChatColorSettings.defaults();

    public ChatColorManager(ChadTag plugin) {
        this.plugin = plugin;
    }

    public ChatColorSettings settings() {
        return settings;
    }

    public void configure(ChatColorSettings next) {
        Set<String> wanted = new HashSet<>();
        for (ChatColorOption option : next.palette().values()) {
            if (!option.permission().isEmpty()) {
                wanted.add(option.permission());
            }
        }
        var manager = plugin.getServer().getPluginManager();
        for (String node : wanted) {
            if (manager.getPermission(node) == null) {
                Permission permission = new Permission(node, "Unlocks a configured ChadTag chat color.", PermissionDefault.FALSE);
                manager.addPermission(permission);
                ownedPermissions.put(node, permission);
            }
        }
        ownedPermissions.entrySet().removeIf(entry -> {
            if (wanted.contains(entry.getKey())) {
                return false;
            }
            if (manager.getPermission(entry.getKey()) == entry.getValue()) {
                manager.removePermission(entry.getValue());
            }
            return true;
        });
        settings = next;
    }

    public EffectiveStyle resolve(Player player, PlayerTagData data, Component prefix, Component suffix, TextColor nameColor) {
        var selected = data.chatColor();
        if (!plugin.getPlayerTagManager().canUseChatColor(player, selected)) {
            return new EffectiveStyle(ChatColorMode.DEFAULT, "", ChatColorStyle.solid(NamedTextColor.WHITE));
        }
        ChatColorStyle style = switch (selected.mode()) {
            case DEFAULT -> ChatColorStyle.solid(NamedTextColor.WHITE);
            case CUSTOM -> settings.palette().get(selected.colorId()).style();
            case NAME -> ChatColorStyle.solid(nameColor);
            case PREFIX -> ChatColorUtil.fromDisplay(prefix, NamedTextColor.WHITE);
            case SUFFIX -> ChatColorUtil.fromDisplay(suffix, NamedTextColor.WHITE);
        };
        return new EffectiveStyle(selected.mode(), selected.mode() == ChatColorMode.CUSTOM ? selected.colorId() : "", style);
    }

    public EffectiveStyle resolve(Player player, PlayerTagData data) {
        var names = plugin.getNameColorManager();
        Component prefix = names.display(data, SelectionSlot.PREFIX_DISPLAY);
        Component suffix = names.display(data, SelectionSlot.SUFFIX_DISPLAY);
        return resolve(player, data, prefix, suffix, names.resolve(player, data, prefix).color());
    }

    public void close() {
        var manager = plugin.getServer().getPluginManager();
        ownedPermissions.forEach((node, permission) -> {
            if (manager.getPermission(node) == permission) {
                manager.removePermission(permission);
            }
        });
        ownedPermissions.clear();
    }

    public record EffectiveStyle(ChatColorMode mode, String colorId, ChatColorStyle style) {
    }
}
