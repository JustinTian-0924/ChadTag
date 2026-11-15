package basementhost.randomchad.model;

import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ChatColorSettings(Map<String, ChatColorOption> palette) {
    public ChatColorSettings {
        palette = Collections.unmodifiableMap(new LinkedHashMap<>(palette));
    }

    public static ChatColorSettings defaults() {
        Map<String, ChatColorOption> palette = new LinkedHashMap<>();
        for (NameColorOption color : NameColorSettings.defaults().palette().values()) {
            palette.put(color.id(), new ChatColorOption(color.id(), color.name(), ChatColorStyle.solid(color.color()),
                    color.icon(), color.id().equals("white") ? "" : "chadtag.chatcolor.option." + color.id(), ""));
        }
        palette.put("sunset", new ChatColorOption("sunset", "落日渐变", new ChatColorStyle(List.of(
                TextColor.color(0xff5f6d), TextColor.color(0xffc371))), Material.ORANGE_DYE,
                "chadtag.chatcolor.option.sunset", ""));
        palette.put("ocean", new ChatColorOption("ocean", "海洋渐变", new ChatColorStyle(List.of(
                TextColor.color(0x36d1dc), TextColor.color(0x5b86e5))), Material.CYAN_DYE,
                "chadtag.chatcolor.option.ocean", ""));
        return new ChatColorSettings(palette);
    }
}
