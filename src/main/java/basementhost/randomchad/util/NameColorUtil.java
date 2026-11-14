package basementhost.randomchad.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.flattener.ComponentFlattener;
import net.kyori.adventure.text.flattener.FlattenerListener;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class NameColorUtil {
    private static final List<NamedTextColor> LEGACY_COLORS = List.of(NamedTextColor.BLACK, NamedTextColor.DARK_BLUE,
            NamedTextColor.DARK_GREEN, NamedTextColor.DARK_AQUA, NamedTextColor.DARK_RED, NamedTextColor.DARK_PURPLE,
            NamedTextColor.GOLD, NamedTextColor.GRAY, NamedTextColor.DARK_GRAY, NamedTextColor.BLUE,
            NamedTextColor.GREEN, NamedTextColor.AQUA, NamedTextColor.RED, NamedTextColor.LIGHT_PURPLE,
            NamedTextColor.YELLOW, NamedTextColor.WHITE);

    private NameColorUtil() {
    }

    public static TextColor parse(String value) {
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        TextColor result = normalized.matches("#[0-9a-f]{6}")
                ? TextColor.fromHexString(normalized) : NamedTextColor.NAMES.value(normalized);
        if (result == null) {
            throw new IllegalArgumentException("Name colors must be named colors or #RRGGBB: " + value);
        }
        return result;
    }

    public static TextColor lastVisibleColor(Component prefix, TextColor fallback) {
        Objects.requireNonNull(fallback, "Missing fallback color.");
        TextColor[] last = {fallback};
        Deque<TextColor> colors = new ArrayDeque<>();
        colors.push(fallback);
        ComponentFlattener.basic().flatten(prefix == null ? Component.empty() : prefix, new FlattenerListener() {
            @Override
            public void pushStyle(Style style) {
                colors.push(style.color() == null ? colors.peek() : style.color());
            }

            @Override
            public void component(String text) {
                if (text.codePoints().anyMatch(code -> !Character.isWhitespace(code) && !Character.isSpaceChar(code))) {
                    last[0] = colors.peek();
                }
            }

            @Override
            public void popStyle(Style style) {
                colors.pop();
            }
        });
        return last[0];
    }

    public static Component coloredName(String playerName, TextColor color) {
        Component result = Component.text(playerName, color);
        // Inherit the color only, never the title's bold/italic/obfuscation or interaction events.
        for (TextDecoration decoration : TextDecoration.values()) {
            result = result.decoration(decoration, false);
        }
        return result;
    }

    public static String legacyColor(TextColor color) {
        int index = LEGACY_COLORS.indexOf(NamedTextColor.nearestTo(color));
        return "\u00a7" + Character.forDigit(index, 16);
    }
}
