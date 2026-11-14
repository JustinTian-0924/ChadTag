package basementhost.randomchad.model;

import org.bukkit.NamespacedKey;

public record AttributeReport(NamespacedKey attribute, double reference, double requested,
                              double allowed, double applied, double result, State state) {
    public enum State {
        ACTIVE,
        LIMITED,
        NATIVE_LIMIT,
        BLOCKED,
        UNSUPPORTED,
        ERROR
    }
}
