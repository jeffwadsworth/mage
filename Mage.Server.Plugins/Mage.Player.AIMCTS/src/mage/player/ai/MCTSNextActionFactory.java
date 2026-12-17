package mage.player.ai;

import mage.game.Game;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.ToIntFunction;

final class MCTSNextActionFactory {
    static final int MAX_ACTIONS = 64;

    // Enumerate small combats exactly. On wide boards always include holding
    // back, a full deployment and alternatives without building a power set.
    static List<Map<UUID, List<UUID>>> assignments(Map<UUID, List<UUID>> choices, ToIntFunction<UUID> capacity) {
        List<Map<UUID, List<UUID>>> plans = new ArrayList<>();
        plans.add(new LinkedHashMap<>());
        Map<UUID, List<UUID>> full = new LinkedHashMap<>();
        int index = 0;
        for (Map.Entry<UUID, List<UUID>> entry : choices.entrySet()) {
            UUID creature = entry.getKey();
            List<UUID> destinations = entry.getValue();
            int limit = Math.min(capacity.applyAsInt(creature), destinations.size());
            if (limit <= 0) {
                continue;
            }
            List<UUID> deployment = new ArrayList<>();
            for (int i = 0; i < limit; i++) {
                deployment.add(destinations.get((index + i) % destinations.size()));
            }
            index++;
            full.put(creature, deployment);

            for (UUID destination : destinations) {
                if (plans.size() >= MAX_ACTIONS - 1) {
                    break;
                }
                int count = plans.size();
                for (int i = 0; i < count && plans.size() < MAX_ACTIONS - 1; i++) {
                    Map<UUID, List<UUID>> old = plans.get(i);
                    List<UUID> assigned = old.get(creature);
                    if (assigned != null && assigned.size() >= limit) {
                        continue;
                    }
                    List<UUID> updated = assigned == null ? new ArrayList<>() : new ArrayList<>(assigned);
                    updated.add(destination);
                    Map<UUID, List<UUID>> plan = new LinkedHashMap<>(old);
                    plan.put(creature, updated);
                    plans.add(plan);
                }
            }
        }
        if (!full.isEmpty()) {
            plans.remove(full);
            plans.add(0, full);
            // At the cap, early combinations can leave later entries unused.
            // Keep the spread assignment and a few common-destination variants.
            if (plans.size() == MAX_ACTIONS && full.size() > 1) {
                int slot = 1;
                for (UUID option : choices.get(full.keySet().iterator().next())) {
                    if (slot > 3) {
                        break;
                    }
                    Map<UUID, List<UUID>> together = new LinkedHashMap<>();
                    for (UUID id : full.keySet()) {
                        if (choices.get(id).contains(option)) {
                            together.put(id, java.util.Collections.singletonList(option));
                        }
                    }
                    if (together.size() == full.size() && !plans.contains(together)) {
                        plans.remove(plans.size() - 1);
                        plans.add(slot++, together);
                    }
                }
            }
        }
        return plans;
    }

    private MCTSNextActionFactory() {
    }

    static List<MCTSNodeNextAction> choices(MCTSPlayer.NextAction action, MCTSPlayer player, Game game) {
        switch (action) {
            case PRIORITY:
                return PriorityNextAction.choices(player, game);
            case SELECT_ATTACKERS:
                return SelectAttackersNextAction.choices(player, game);
            case SELECT_BLOCKERS:
                return SelectBlockersNextAction.choices(player, game);
            default:
                throw new IllegalArgumentException("Unsupported decision " + action);
        }
    }
}
