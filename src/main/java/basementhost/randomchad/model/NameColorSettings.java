package basementhost.randomchad.model;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record NameColorSettings(TextColor fallback, Map<String, NameColorOption> palette) {
    public NameColorSettings {
        Objects.requireNonNull(fallback, "Missing name color fallback.");
        palette = Collections.unmodifiableMap(new LinkedHashMap<>(palette));
    }

    public static NameColorSettings defaults() {
        String[] ids = {"white", "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold",
                "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow"};
        String[] names = {"白色", "黑色", "深蓝色", "深绿色", "深青色", "深红色", "深紫色", "金色",
                "浅灰色", "深灰色", "蓝色", "绿色", "青色", "红色", "粉紫色", "黄色"};
        Material[] icons = {Material.WHITE_DYE, Material.BLACK_DYE, Material.BLUE_DYE, Material.GREEN_DYE,
                Material.CYAN_DYE, Material.RED_DYE, Material.PURPLE_DYE, Material.ORANGE_DYE, Material.LIGHT_GRAY_DYE,
                Material.GRAY_DYE, Material.LIGHT_BLUE_DYE, Material.LIME_DYE, Material.CYAN_DYE, Material.RED_DYE,
                Material.PINK_DYE, Material.YELLOW_DYE};
        Map<String, NameColorOption> palette = new LinkedHashMap<>();
        for (int index = 0; index < ids.length; index++) {
            palette.put(ids[index], new NameColorOption(ids[index], names[index], NamedTextColor.NAMES.value(ids[index]), icons[index]));
        }
        return new NameColorSettings(NamedTextColor.WHITE, palette);
    }
}
