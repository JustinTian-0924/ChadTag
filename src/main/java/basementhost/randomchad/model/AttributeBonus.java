package basementhost.randomchad.model;

import org.bukkit.NamespacedKey;

public record AttributeBonus(NamespacedKey attribute, BonusMode mode, double value) {
    public AttributeBonus {
        if (attribute == null || mode == null || !Double.isFinite(value)) {
            throw new IllegalArgumentException("An attribute bonus requires a key, mode and finite value.");
        }
    }
}
