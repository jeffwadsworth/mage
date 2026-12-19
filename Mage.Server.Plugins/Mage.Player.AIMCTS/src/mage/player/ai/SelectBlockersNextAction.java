package mage.player.ai;

import mage.game.Game;
import mage.game.combat.CombatGroup;
import mage.game.permanent.Permanent;
import mage.players.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class SelectBlockersNextAction extends MCTSNodeNextAction {
    private final Map<UUID, List<UUID>> blocks;

    private SelectBlockersNextAction(UUID actor, Map<UUID, List<UUID>> blocks) {
        super(actor, "block/" + blocks);
        this.blocks = blocks;
    }

    static List<MCTSNodeNextAction> choices(MCTSPlayer player, Game game) {
        return choices(player, game, capacity -> { });
    }

    static List<MCTSNodeNextAction> choices(MCTSPlayer player, Game game, java.util.function.IntConsumer truncated) {
        Map<UUID, List<UUID>> choices = new LinkedHashMap<>();
        for (Permanent blocker : player.getAvailableBlockers(game)) {
            for (CombatGroup group : game.getCombat().getGroups()) {
                if (player.getId().equals(group.getDefendingPlayerId()) && !group.getAttackers().isEmpty()
                        && !group.getBlockers().contains(blocker.getId()) && group.canBlock(blocker, game)) {
                    choices.computeIfAbsent(blocker.getId(), id -> new ArrayList<>()).add(group.getAttackers().get(0));
                }
            }
        }
        List<MCTSNodeNextAction> result = new ArrayList<>();
        java.util.function.ToIntFunction<UUID> capacity = id -> {
            Permanent blocker = game.getPermanent(id);
            return blocker.getMaxBlocks() == 0 ? Integer.MAX_VALUE : blocker.getMaxBlocks() - blocker.getBlocking();
        };
        List<Map<UUID, List<UUID>>> plans = MCTSNextActionFactory.assignments(choices, capacity);
        // The generator reserves its last slot for a spread plan. When
        // already present it can stop one short of the nominal cap.
        if (plans.size() >= MCTSNextActionFactory.MAX_ACTIONS - 1) {
            truncated.accept(choices.entrySet().stream().mapToInt(entry ->
                    Math.max(0, Math.min(entry.getValue().size(), capacity.applyAsInt(entry.getKey())))).sum());
        }
        for (Map<UUID, List<UUID>> plan : plans) {
            if (validCounts(plan, game)) {
                result.add(new SelectBlockersNextAction(player.getId(), plan));
            }
        }
        return result;
    }

    private static boolean validCounts(Map<UUID, List<UUID>> blocks, Game game) {
        for (CombatGroup group : game.getCombat().getGroups()) {
            for (UUID id : group.getAttackers()) {
                Permanent attacker = game.getPermanent(id);
                int count = group.getBlockers().size() + (int) blocks.values().stream().filter(ids -> ids.contains(id)).count();
                if (attacker != null && count > 0 && (count < attacker.getMinBlockedBy()
                        || (attacker.getMaxBlockedBy() > 0 && count > attacker.getMaxBlockedBy()))) {
                    return false;
                }
            }
        }
        return true;
    }

    int size() {
        return blocks.size();
    }

    @Override
    String describe(Game game) {
        return AiAnalysis.describe(game, blocks, false);
    }

    @Override
    boolean apply(Player player, Game game) {
        for (Map.Entry<UUID, List<UUID>> pair : blocks.entrySet()) {
            for (UUID attacker : pair.getValue()) {
                CombatGroup group = game.getCombat().findGroup(attacker);
                if (group == null || group.getBlockers().contains(pair.getKey())) {
                    continue;
                }
                player.declareBlocker(player.getId(), pair.getKey(), attacker, game, false);
                if (!group.getBlockers().contains(pair.getKey())) {
                    return false;
                }
            }
        }
        return true;
    }
}
