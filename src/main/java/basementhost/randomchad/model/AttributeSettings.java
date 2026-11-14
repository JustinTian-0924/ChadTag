package basementhost.randomchad.model;

import org.bukkit.NamespacedKey;

import java.util.Map;

public record AttributeSettings(long refreshTicks, Map<NamespacedKey, AttributeLimit> limits) {
    public AttributeSettings {
        limits = Map.copyOf(limits);
    }

    public AttributeLimit limitFor(NamespacedKey key) {
        return limits.getOrDefault(key, AttributeLimit.unlimited());
    }
}
