package mage.player.ai;

import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.players.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class SelectAttackersNextAction extends MCTSNodeNextAction {
    private final Map<UUID, List<UUID>> attacks;

    private SelectAttackersNextAction(UUID actor, Map<UUID, List<UUID>> attacks) {
        super(actor, "attack/" + attacks);
        this.attacks = attacks;
    }

    static List<MCTSNodeNextAction> choices(MCTSPlayer player, Game game) {
        Map<UUID, List<UUID>> choices = new LinkedHashMap<>();
        for (UUID defender : game.getCombat().getDefenders()) {
            for (Permanent attacker : player.getAvailableAttackers(defender, game)) {
                if (!attacker.isAttacking()) {
                    choices.computeIfAbsent(attacker.getId(), id -> new ArrayList<>()).add(defender);
                }
            }
        }
        List<MCTSNodeNextAction> result = new ArrayList<>();
        for (Map<UUID, List<UUID>> plan : MCTSNextActionFactory.assignments(choices, id -> 1)) {
            result.add(new SelectAttackersNextAction(player.getId(), plan));
        }
        return result;
    }

    int powerAgainst(Game game, UUID defender) {
        return attacks.entrySet().stream().filter(entry -> entry.getValue().contains(defender))
                .map(entry -> game.getPermanent(entry.getKey())).filter(java.util.Objects::nonNull)
                .mapToInt(p -> Math.max(0, p.getPower().getValue())).sum();
    }

    int powerAgainst(Game game, UUID defender, int covered) {
        return attacks.entrySet().stream().filter(entry -> entry.getValue().contains(defender))
                .map(entry -> game.getPermanent(entry.getKey())).filter(java.util.Objects::nonNull)
                .map(p -> Math.max(0, p.getPower().getValue()))
                .sorted(java.util.Comparator.reverseOrder()).skip(covered).mapToInt(Integer::intValue).sum();
    }

    boolean includes(UUID creature) {
        return attacks.containsKey(creature);
    }

    int size() {
        return attacks.size();
    }

    boolean hasPower(Game game) {
        return attacks.keySet().stream().map(game::getPermanent)
                .anyMatch(p -> p != null && p.getPower().getValue() > 0);
    }

    boolean lostAttacker(Game game) {
        return attacks.keySet().stream().anyMatch(id -> game.getPermanent(id) == null);
    }

    @Override
    String describe(Game game) {
        return AiAnalysis.describe(game, attacks, true);
    }

    @Override
    boolean apply(Player player, Game game) {
        for (Map.Entry<UUID, List<UUID>> pair : attacks.entrySet()) {
            player.declareAttacker(pair.getKey(), pair.getValue().get(0), game, false);
            if (!pair.getValue().get(0).equals(game.getCombat().getDefenderId(pair.getKey()))) {
                return false;
            }
        }
        return true;
    }
}
