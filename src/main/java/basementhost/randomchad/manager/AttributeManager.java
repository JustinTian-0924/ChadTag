package basementhost.randomchad.manager;

import basementhost.randomchad.ChadTag;
import basementhost.randomchad.model.AttributeBonus;
import basementhost.randomchad.model.AttributeLimit;
import basementhost.randomchad.model.AttributeReport;
import basementhost.randomchad.model.AttributeSettings;
import basementhost.randomchad.model.AttributeTotals;
import basementhost.randomchad.model.PlayerTagData;
import basementhost.randomchad.model.SelectionSlot;
import basementhost.randomchad.model.TagDefinition;
import basementhost.randomchad.util.AttributeMath;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

// Server-thread-only. One transient modifier per attribute belongs to ChadTag.
public final class AttributeManager {
    private static final NamespacedKey MODIFIER_KEY = Objects.requireNonNull(NamespacedKey.fromString("chadtag:title_bonus"));
    private final ChadTag plugin;
    private final Map<UUID, Map<NamespacedKey, AppliedAttribute>> applied = new HashMap<>();
    private final Set<UUID> pending = new HashSet<>();
    private final Set<UUID> refreshing = new HashSet<>();
    private final Set<String> warned = new HashSet<>();
    private AttributeSettings settings = new AttributeSettings(5, Map.of());

    public AttributeManager(ChadTag plugin) {
        this.plugin = plugin;
    }

    public void configure(AttributeSettings settings) {
        this.settings = settings;
    }

    public void refresh(Player player) {
        if (!player.isOnline() || player.isDead() || !refreshing.add(player.getUniqueId())) {
            return;
        }
        try {
            refreshLoaded(player);
        } finally {
            refreshing.remove(player.getUniqueId());
        }
    }

    private void refreshLoaded(Player player) {
        PlayerTagData data = plugin.getPlayerTagManager().reconcileCached(player);
        if (data == null) {
            remove(player);
            return;
        }
        Map<NamespacedKey, AttributeTotals> desired = collect(player, data);
        Map<NamespacedKey, AppliedAttribute> current = applied.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        for (NamespacedKey key : new ArrayList<>(current.keySet())) {
            if (!desired.containsKey(key)) {
                removeModifier(player, key);
                current.remove(key);
            }
        }
        for (Map.Entry<NamespacedKey, AttributeTotals> entry : desired.entrySet()) {
            NamespacedKey key = entry.getKey();
            current.put(key, update(player, key, entry.getValue(), current.get(key)));
        }
        if (current.isEmpty()) {
            applied.remove(player.getUniqueId());
        }
    }

    private Map<NamespacedKey, AttributeTotals> collect(Player player, PlayerTagData data) {
        Map<NamespacedKey, AttributeTotals> result = new HashMap<>();
        Set<String> counted = new HashSet<>();
        for (SelectionSlot slot : SelectionSlot.values()) {
            if (!slot.isAttributes()) {
                continue;
            }
            TagDefinition tag = plugin.getTagManager().find(data.selections().get(slot));
            if (tag == null || tag.position() != slot.position() || !counted.add(tag.id())
                    || !plugin.getPlayerTagManager().isUnlocked(player, tag, data)) {
                continue;
            }
            for (AttributeBonus bonus : tag.attributes()) {
                result.compute(bonus.attribute(), (key, totals) ->
                        (totals == null ? AttributeTotals.empty() : totals).plus(bonus.mode(), bonus.value()));
            }
        }
        return result;
    }

    private AppliedAttribute update(Player player, NamespacedKey key, AttributeTotals totals, AppliedAttribute previous) {
        Attribute attribute = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE).get(key);
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        if (instance == null) {
            return new AppliedAttribute(null, null, new AttributeReport(key, 0, 0, 0, 0, 0, AttributeReport.State.UNSUPPORTED));
        }
        List<AttributeModifier> outside = instance.getModifiers().stream()
                .filter(modifier -> !modifier.getKey().equals(MODIFIER_KEY))
                .sorted(Comparator.comparing(modifier -> modifier.getKey().asString())).toList();
        AttributeInput input = new AttributeInput(instance.getBaseValue(), outside, totals, settings.limitFor(key));
        AttributeModifier owned = instance.getModifier(MODIFIER_KEY);
        if (previous != null && input.equals(previous.input()) && Objects.equals(owned, previous.modifier())
                && previous.report().state() != AttributeReport.State.ERROR
                && previous.report().state() != AttributeReport.State.BLOCKED
                && AttributeMath.close(instance.getValue(), previous.report().result())) {
            return previous;
        }
        if (owned != null) {
            instance.removeModifier(MODIFIER_KEY);
        }
        double reference = instance.getValue();
        try {
            AttributeMath.Calculation calculation = AttributeMath.calculate(input.base(), reference, totals, input.limit());
            AttributeModifier replacement = null;
            AttributeReport.State state = AttributeMath.close(calculation.requested(), calculation.allowed())
                    ? AttributeReport.State.ACTIVE : AttributeReport.State.LIMITED;
            if (calculation.allowed() != 0.0) {
                double additions = 0;
                double scalarSum = 0;
                double multiplier = 1;
                for (AttributeModifier modifier : outside) {
                    switch (modifier.getOperation()) {
                        case ADD_NUMBER -> additions += modifier.getAmount();
                        case ADD_SCALAR -> scalarSum += modifier.getAmount();
                        case MULTIPLY_SCALAR_1 -> multiplier *= 1 + modifier.getAmount();
                    }
                }
                try {
                    double amount = AttributeMath.nativeAddition(input.base(), additions, scalarSum, multiplier,
                            reference + calculation.allowed());
                    replacement = new AttributeModifier(MODIFIER_KEY, amount, AttributeModifier.Operation.ADD_NUMBER);
                    instance.addTransientModifier(replacement);
                } catch (IllegalArgumentException exception) {
                    state = AttributeReport.State.BLOCKED;
                    replacement = null;
                    if (instance.getModifier(MODIFIER_KEY) != null) {
                        instance.removeModifier(MODIFIER_KEY);
                    }
                    warn(player, key, exception);
                }
            }
            double result = instance.getValue();
            double actual = result - reference;
            if (state != AttributeReport.State.BLOCKED && !AttributeMath.close(actual, calculation.allowed())) {
                state = AttributeReport.State.NATIVE_LIMIT;
            }
            clampHealth(player, attribute);
            if (state != AttributeReport.State.BLOCKED) {
                warned.remove(player.getUniqueId() + ":" + key);
            }
            return new AppliedAttribute(input, replacement,
                    new AttributeReport(key, reference, calculation.requested(), calculation.allowed(), actual, result, state));
        } catch (RuntimeException exception) {
            if (instance.getModifier(MODIFIER_KEY) != null) {
                instance.removeModifier(MODIFIER_KEY);
            }
            clampHealth(player, attribute);
            warn(player, key, exception);
            return new AppliedAttribute(input, null,
                    new AttributeReport(key, reference, 0, 0, 0, instance.getValue(), AttributeReport.State.ERROR));
        }
    }

    public void refreshActive() {
        for (UUID playerId : new ArrayList<>(applied.keySet())) {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                applied.remove(playerId);
            } else {
                refresh(player);
            }
        }
    }

    public void refreshOnline() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            refresh(player);
        }
    }

    public void requestRefresh(Player player) {
        UUID playerId = player.getUniqueId();
        if (!plugin.isEnabled() || !pending.add(playerId)) {
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            pending.remove(playerId);
            Player current = Bukkit.getPlayer(playerId);
            if (plugin.isEnabled() && current != null) {
                refresh(current);
            }
        });
    }

    public List<AttributeReport> reports(Player player) {
        refresh(player);
        return applied.getOrDefault(player.getUniqueId(), Map.of()).values().stream()
                .map(AppliedAttribute::report).sorted(Comparator.comparing(report -> report.attribute().asString())).toList();
    }

    public void remove(Player player) {
        for (Attribute attribute : RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)) {
            AttributeInstance instance = player.getAttribute(attribute);
            if (instance != null && instance.getModifier(MODIFIER_KEY) != null) {
                instance.removeModifier(MODIFIER_KEY);
                clampHealth(player, attribute);
            }
        }
        applied.remove(player.getUniqueId());
        warned.removeIf(key -> key.startsWith(player.getUniqueId() + ":"));
    }

    public void removeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            remove(player);
        }
        applied.clear();
        pending.clear();
        warned.clear();
    }

    private void removeModifier(Player player, NamespacedKey key) {
        Attribute attribute = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE).get(key);
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        if (instance != null && instance.getModifier(MODIFIER_KEY) != null) {
            instance.removeModifier(MODIFIER_KEY);
            clampHealth(player, attribute);
        }
    }

    private void clampHealth(Player player, Attribute attribute) {
        if (attribute == Attribute.MAX_HEALTH && !player.isDead()) {
            AttributeInstance maximum = player.getAttribute(Attribute.MAX_HEALTH);
            if (maximum != null && maximum.getValue() > 0 && player.getHealth() > maximum.getValue()) {
                // Increasing the maximum never heals; lowering it only trims health above the new maximum.
                player.setHealth(maximum.getValue());
            }
        }
    }

    private void warn(Player player, NamespacedKey key, RuntimeException exception) {
        if (warned.add(player.getUniqueId() + ":" + key)) {
            plugin.getLogger().log(Level.WARNING, "Could not apply ChadTag attribute " + key + " for " + player.getUniqueId(), exception);
        }
    }

    private record AttributeInput(double base, List<AttributeModifier> outside, AttributeTotals totals, AttributeLimit limit) {
    }

    private record AppliedAttribute(AttributeInput input, AttributeModifier modifier, AttributeReport report) {
    }
}
