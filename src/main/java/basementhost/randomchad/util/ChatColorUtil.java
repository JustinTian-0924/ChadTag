package basementhost.randomchad.util;

import basementhost.randomchad.model.ChatColorStyle;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.flattener.FlattenerListener;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

public final class ChatColorUtil {
    private ChatColorUtil() {
    }

    public static ChatColorStyle fromDisplay(Component display, TextColor fallback) {
        Objects.requireNonNull(fallback, "Missing fallback color.");
        long[] count = {0};
        visit(display, fallback, color -> count[0]++);
        if (count[0] == 0) {
            return ChatColorStyle.solid(fallback);
        }
        int samples = (int) Math.min(count[0], ChatColorStyle.MAX_COLORS);
        List<TextColor> colors = new ArrayList<>(samples);
        long[] index = {0};
        // Evenly stretch the actual visible color strip; long titles produce at most 64 stops.
        visit(display, fallback, color -> {
            if (colors.size() < samples) {
                long target = samples == 1 ? 0 : Math.round(colors.size() * (double) (count[0] - 1) / (samples - 1));
                if (index[0] == target) {
                    colors.add(color);
                }
            }
            index[0]++;
        });
        return new ChatColorStyle(colors);
    }

    private static void visit(Component display, TextColor fallback, java.util.function.Consumer<TextColor> visitor) {
        Deque<TextColor> colors = new ArrayDeque<>();
        colors.push(fallback);
        ComponentFlattener.basic().flatten(display == null ? Component.empty() : display, new FlattenerListener() {
            @Override
            public void pushStyle(Style style) {
                colors.push(style.color() == null ? colors.peek() : style.color());
            }

            @Override
            public void component(String text) {
                text.codePoints().filter(code -> !Character.isWhitespace(code) && !Character.isSpaceChar(code))
                        .forEach(code -> visitor.accept(colors.peek()));
            }

            @Override
            public void popStyle(Style style) {
                colors.pop();
            }
        });
    }
}
