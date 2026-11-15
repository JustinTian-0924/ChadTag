package basementhost.randomchad.model;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;

import java.util.List;
import java.util.stream.Collectors;

// A bounded color strip, without text, decorations or interaction events.
public record ChatColorStyle(List<TextColor> colors) {
    public static final int MAX_COLORS = 64;

    public ChatColorStyle {
        colors = List.copyOf(colors);
        if (colors.isEmpty() || colors.size() > MAX_COLORS) {
            throw new IllegalArgumentException("A chat color style needs 1-64 colors.");
        }
        int first = colors.getFirst().value();
        if (colors.stream().allMatch(color -> color.value() == first)) {
            colors = List.of(colors.getFirst());
        }
    }

    public static ChatColorStyle solid(TextColor color) {
        return new ChatColorStyle(List.of(color));
    }

    public boolean gradient() {
        return colors.size() > 1;
    }

    public String start() {
        return gradient() ? "<gradient:" + colors.stream().map(TextColor::asHexString).collect(Collectors.joining(":")) + ">"
                : "<color:" + colors.getFirst().asHexString() + ">";
    }

    public String end() {
        return gradient() ? "</gradient>" : "</color>";
    }

    public Component apply(Component literal) {
        return MiniMessage.miniMessage().deserialize(start() + "<body>" + end(), Placeholder.component("body", literal));
    }
}
