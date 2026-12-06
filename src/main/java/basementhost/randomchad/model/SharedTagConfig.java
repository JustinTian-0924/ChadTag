package basementhost.randomchad.model;

import org.bukkit.NamespacedKey;

import java.util.Map;

// Older revisions contain only a catalog and have no shared gameplay settings.
public record SharedTagConfig(TagCatalog catalog, Rules rules) {
    public record Rules(NameColorSettings nameColors, ChatColorSettings chatColors,
                        Map<NamespacedKey, AttributeLimit> attributeLimits, ExpiryReminderSettings expiryReminders) {
        public Rules {
            attributeLimits = Map.copyOf(attributeLimits);
        }
    }
}
