package basementhost.randomchad.model;

import org.bukkit.NamespacedKey;

import java.util.Map;
import java.util.Set;
import java.util.EnumSet;

public record AttributeSettings(AttributeRefreshMode mode, long refreshTicks, Set<AttributeRefreshTrigger> events,
                                Map<NamespacedKey, AttributeLimit> limits) {
    public AttributeSettings {
        if (mode == null || refreshTicks < 1 || refreshTicks > 72_000) {
            throw new IllegalArgumentException("Invalid attribute refresh mode or interval.");
        }
        events = Set.copyOf(events);
        limits = Map.copyOf(limits);
    }

    public static AttributeSettings defaults() {
        return new AttributeSettings(AttributeRefreshMode.HYBRID, 300, EnumSet.allOf(AttributeRefreshTrigger.class), Map.of());
    }

    public boolean periodicEnabled() {
        return mode != AttributeRefreshMode.TITLE_ONLY;
    }

    public boolean allowsEvent(AttributeRefreshTrigger trigger) {
        return mode == AttributeRefreshMode.HYBRID && events.contains(trigger);
    }

    public AttributeLimit limitFor(NamespacedKey key) {
        return limits.getOrDefault(key, AttributeLimit.unlimited());
    }
}
