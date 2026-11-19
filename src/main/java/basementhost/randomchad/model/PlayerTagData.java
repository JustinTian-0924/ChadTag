package basementhost.randomchad.model;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// Immutable snapshots let a failed save leave the previous player state intact.
public record PlayerTagData(UUID playerId, String lastName, Set<String> grants, Map<SelectionSlot, String> selections,
                            NameColorSelection nameColor, ChatColorSelection chatColor, Map<String, Long> temporaryGrants,
                            Set<String> selectionRechecks) {
    public PlayerTagData {
        if (playerId == null || nameColor == null || chatColor == null) {
            throw new IllegalArgumentException("Missing player UUID or color selection.");
        }
        grants = Set.copyOf(grants);
        selections = Map.copyOf(selections);
        temporaryGrants = Map.copyOf(temporaryGrants);
        selectionRechecks = Set.copyOf(selectionRechecks);
    }

    public static PlayerTagData empty(UUID playerId) {
        return new PlayerTagData(playerId, null, Set.of(), Map.of(), NameColorSelection.prefix(), ChatColorSelection.defaults(), Map.of(), Set.of());
    }

    public PlayerTagData withName(String name) {
        return new PlayerTagData(playerId, name, grants, selections, nameColor, chatColor, temporaryGrants, selectionRechecks);
    }

    public PlayerTagData withGrant(String id, boolean granted) {
        Set<String> updated = new HashSet<>(grants);
        if (granted) {
            updated.add(id);
        } else {
            updated.remove(id);
        }
        return new PlayerTagData(playerId, lastName, updated, selections, nameColor, chatColor, temporaryGrants, selectionRechecks);
    }

    public PlayerTagData withSelection(TagPosition position, SelectionMode mode, String id) {
        Map<SelectionSlot, String> updated = new EnumMap<>(SelectionSlot.class);
        updated.putAll(selections);
        for (SelectionSlot slot : SelectionSlot.values()) {
            if (slot.matches(position, mode)) {
                if (id == null) {
                    updated.remove(slot);
                } else {
                    updated.put(slot, id);
                }
            }
        }
        return withSelections(updated);
    }

    public PlayerTagData withSelections(Map<SelectionSlot, String> updated) {
        return new PlayerTagData(playerId, lastName, grants, updated, nameColor, chatColor, temporaryGrants, selectionRechecks);
    }

    public PlayerTagData withNameColor(NameColorSelection selection) {
        return new PlayerTagData(playerId, lastName, grants, selections, selection, chatColor, temporaryGrants, selectionRechecks);
    }

    public PlayerTagData withChatColor(ChatColorSelection selection) {
        return new PlayerTagData(playerId, lastName, grants, selections, nameColor, selection, temporaryGrants, selectionRechecks);
    }

    public PlayerTagData withTemporaryGrant(String id, long expiresAt) {
        if (!TagDefinition.isValidId(id) || expiresAt <= 0) {
            throw new IllegalArgumentException("Invalid temporary grant.");
        }
        Map<String, Long> updated = new java.util.HashMap<>(temporaryGrants);
        updated.put(id, expiresAt);
        return withTemporaryGrants(updated);
    }

    public PlayerTagData withoutTemporaryGrant(String id) {
        Map<String, Long> updated = new java.util.HashMap<>(temporaryGrants);
        updated.remove(id);
        return withTemporaryGrants(updated);
    }

    public PlayerTagData withoutExpiredTemporaryGrants(long now) {
        if (temporaryGrants.values().stream().noneMatch(expiresAt -> expiresAt <= now)) {
            return this;
        }
        Map<String, Long> updated = new java.util.HashMap<>(temporaryGrants);
        updated.entrySet().removeIf(entry -> entry.getValue() <= now);
        return withTemporaryGrants(updated);
    }

    private PlayerTagData withTemporaryGrants(Map<String, Long> updated) {
        return new PlayerTagData(playerId, lastName, grants, selections, nameColor, chatColor, updated, selectionRechecks);
    }

    public PlayerTagData expireOffline(long now) {
        PlayerTagData result = this;
        for (var entry : temporaryGrants.entrySet()) {
            if (entry.getValue() <= now && !grants.contains(entry.getKey())) {
                result = result.recheckSelection(entry.getKey());
            }
        }
        return result.withoutExpiredTemporaryGrants(now);
    }

    public PlayerTagData recheckSelection(String id) {
        if (!selections.containsValue(id) || selectionRechecks.contains(id)) {
            return this;
        }
        Set<String> updated = new HashSet<>(selectionRechecks);
        updated.add(id);
        return withSelectionRechecks(updated);
    }

    public PlayerTagData withSelectionRechecks(Set<String> updated) {
        return new PlayerTagData(playerId, lastName, grants, selections, nameColor, chatColor, temporaryGrants, updated);
    }

    public boolean sameAttributeSelections(PlayerTagData other) {
        return other != null && java.util.Objects.equals(selections.get(SelectionSlot.PREFIX_ATTRIBUTES),
                other.selections.get(SelectionSlot.PREFIX_ATTRIBUTES))
                && java.util.Objects.equals(selections.get(SelectionSlot.SUFFIX_ATTRIBUTES),
                other.selections.get(SelectionSlot.SUFFIX_ATTRIBUTES));
    }
}
