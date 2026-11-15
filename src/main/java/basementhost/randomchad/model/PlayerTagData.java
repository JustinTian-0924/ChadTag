package basementhost.randomchad.model;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

// Immutable snapshots let a failed save leave the previous player state intact.
public record PlayerTagData(UUID playerId, String lastName, Set<String> grants, Map<SelectionSlot, String> selections,
                            NameColorSelection nameColor, ChatColorSelection chatColor) {
    public PlayerTagData {
        if (playerId == null || nameColor == null || chatColor == null) {
            throw new IllegalArgumentException("Missing player UUID or color selection.");
        }
        grants = Set.copyOf(grants);
        selections = Map.copyOf(selections);
    }

    public static PlayerTagData empty(UUID playerId) {
        return new PlayerTagData(playerId, null, Set.of(), Map.of(), NameColorSelection.prefix(), ChatColorSelection.defaults());
    }

    public PlayerTagData withName(String name) {
        return new PlayerTagData(playerId, name, grants, selections, nameColor, chatColor);
    }

    public PlayerTagData withGrant(String id, boolean granted) {
        Set<String> updated = new HashSet<>(grants);
        if (granted) {
            updated.add(id);
        } else {
            updated.remove(id);
        }
        return new PlayerTagData(playerId, lastName, updated, selections, nameColor, chatColor);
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
        return new PlayerTagData(playerId, lastName, grants, updated, nameColor, chatColor);
    }

    public PlayerTagData withNameColor(NameColorSelection selection) {
        return new PlayerTagData(playerId, lastName, grants, selections, selection, chatColor);
    }

    public PlayerTagData withChatColor(ChatColorSelection selection) {
        return new PlayerTagData(playerId, lastName, grants, selections, nameColor, selection);
    }
}
