package basementhost.randomchad.hook;

import basementhost.randomchad.ChadTag;
import me.clip.placeholderapi.PlaceholderAPIPlugin;
import me.clip.placeholderapi.expansion.manager.LocalExpansionManager;

public final class PlaceholderApiHook {
    private PlaceholderApiHook() {
    }

    // The core keeps only Runnable, so optional PlaceholderAPI types never appear in core fields or method signatures.
    public static Runnable register(ChadTag plugin) {
        LocalExpansionManager manager = PlaceholderAPIPlugin.getInstance().getLocalExpansionManager();
        if (manager.getExpansion("ctag") != null) {
            return null;
        }
        ChadTagExpansion expansion = new ChadTagExpansion(plugin);
        if (!expansion.register()) {
            return null;
        }
        return () -> {
            if (manager.getExpansion("ctag") == expansion) {
                manager.unregister(expansion);
            }
        };
    }
}
