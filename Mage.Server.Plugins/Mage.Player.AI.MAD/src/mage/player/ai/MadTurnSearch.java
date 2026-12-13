package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.effects.RestrictionEffect;
import mage.game.Game;
import mage.game.combat.CombatGroup;
import mage.game.permanent.Permanent;
import mage.player.ai.score.ArtificialScoringSystem;
import mage.player.ai.score.GameStateEvaluator2;
import mage.players.Player;

import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Search only declarations after the priority tree reaches a leaf. Players pass
 * optional priority, but the engine still resolves the stack and plays cleanup.
 * Every branch owns its game. Only the winning declaration is replayed live.
 */
final class MadTurnSearch {
    private final UUID perspective;
    private final int width;
    private int remaining;
    private final long deadline;
    private int priorities;
    private UUID pending;
    private boolean attacking;

    private MadTurnSearch(UUID perspective, int width, int nodes, long millis) {
        this.perspective = perspective;
        this.width = width;
        remaining = nodes;
        deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
    }

    static void declare(Game game, UUID actor, boolean attack, int seconds) {
        MadTurnSearch search = new MadTurnSearch(actor, 128, 512, Math.max(1L, seconds) * 1000);
        Result result = search.choose(game, actor, attack, Integer.MIN_VALUE, Integer.MAX_VALUE);
        if (result != null) {
            apply(game, actor, attack, result.plan);
        }
    }

    static int score(Game game, UUID player) {
        if (game.checkIfGameIsOver()) {
            return evaluate(game, player);
        }
        MadTurnSearch search = new MadTurnSearch(player, 16, 48, 500);
        Integer result = search.finish(search.copy(game), Integer.MIN_VALUE, Integer.MAX_VALUE);
        return result == null ? evaluate(game, player) : result;
    }

    private static int evaluate(Game game, UUID player) {
        int score = GameStateEvaluator2.evaluate(player, game, false).getTotalScore();
        if (game.checkIfGameIsOver()) {
            return score;
        }
        // Preserve board presence when both players are healthy. At low life
        // the evaluator's steep survival curve takes precedence.
        for (Player current : game.getPlayers().values()) {
            int reserve = Math.max(0, Math.min(20, current.getLife()) - 10);
            int adjustment = -100 * reserve;
            for (Permanent permanent : game.getBattlefield().getAllActivePermanents(current.getId())) {
                if (permanent.isTapped()) {
                    adjustment += permanent.isCreature(game) ? -80 : ArtificialScoringSystem.getTappedScore(game, permanent);
                }
            }
            score += current.getId().equals(player) ? adjustment : -adjustment;
        }
        return score;
    }

    private boolean exhausted() {
        return remaining <= 0 || timedOut();
    }

    private boolean timedOut() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0;
    }

    private Game copy(Game game) {
        Game sim = game.createSimulationForAI();
        sim.setGameOptions(game.getOptions().copy());
        sim.getOptions().stopOnTurn = null;
        sim.setCustomData(this);
        for (Player player : sim.getPlayers().values()) {
            if (!(player instanceof SimulatedPlayer2)) {
                sim.getState().getPlayers().put(player.getId(), new SimulatedPlayer2(player, perspective.equals(player.getId())));
            }
        }
        return sim;
    }

    void request(Game game, UUID actor, boolean attack) {
        pending = actor;
        attacking = attack;
        game.pause();
    }

    void priority(Game game) {
        if (++priorities > 256 || timedOut()) {
            game.pause();
        }
    }

    private Integer finish(Game game, int alpha, int beta) {
        pending = null;
        priorities = 0;
        game.getState().resume();
        game.getPlayers().resetPassed();
        // Resume the interrupted step, including the declaration events. Calling
        // Game.resume here would also play the next player's turn.
        game.getTurn().resumePlay(game, true);
        if (pending != null) {
            Result result = choose(game, pending, attacking, alpha, beta);
            return result == null ? null : result.value;
        }
        return game.isPaused() ? null : evaluate(game, perspective);
    }

    private static final class Result {
        final Map<UUID, List<UUID>> plan;
        final int value;

        Result(Map<UUID, List<UUID>> plan, int value) {
            this.plan = plan;
            this.value = value;
        }
    }

    private Result choose(Game game, UUID actor, boolean attack, int alpha, int beta) {
        boolean maximize = actor.equals(perspective);
        Result best = null;
        if (exhausted()) {
            return null;
        }
        for (Map<UUID, List<UUID>> plan : plans(game, actor, attack)) {
            if (exhausted()) {
                break;
            }
            Game sim = copy(game);
            if (!apply(sim, actor, attack, plan) || !legal(sim, actor, attack)) {
                continue;
            }
            remaining--;
            Integer value = finish(sim, alpha, beta);
            // An interrupted playout must not beat a completed line on a
            // transient board (for example before lethal damage is dealt).
            if (value == null) {
                continue;
            }
            if (best == null || (maximize ? value > best.value : value < best.value)) {
                best = new Result(plan, value);
            }
            if (maximize) {
                alpha = Math.max(alpha, value);
            } else {
                beta = Math.min(beta, value);
            }
            if (alpha >= beta || value == (maximize ? GameStateEvaluator2.WIN_GAME_SCORE : GameStateEvaluator2.LOSE_GAME_SCORE)) {
                break;
            }
        }
        return best;
    }

    private static boolean legal(Game game, UUID actor, boolean attack) {
        Player player = game.getPlayer(actor);
        if (!attack) {
            return game.getCombat().checkBlockRestrictions(player, game)
                    && game.getCombat().checkBlockRequirementsAfter(player, player, game)
                    && game.getCombat().checkBlockRestrictionsAfter(player, player, game);
        }
        Set<UUID> attackers = game.getCombat().getAttackers();
        for (UUID id : attackers) {
            Permanent creature = game.getPermanent(id);
            for (Map.Entry<RestrictionEffect, Set<Ability>> entry :
                    game.getContinuousEffects().getApplicableRestrictionEffects(creature, game).entrySet()) {
                for (Ability source : entry.getValue()) {
                    if (!entry.getKey().canAttackCheckAfter(attackers.size(), source, game, true)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean apply(Game game, UUID actor, boolean attack, Map<UUID, List<UUID>> plan) {
        Player player = game.getPlayer(actor);
        for (Map.Entry<UUID, List<UUID>> assignment : plan.entrySet()) {
            UUID creature = assignment.getKey();
            for (UUID target : assignment.getValue()) {
                if (attack) {
                    player.declareAttacker(creature, target, game, false);
                    if (!target.equals(game.getCombat().getDefenderId(creature))) {
                        return false;
                    }
                } else {
                    player.declareBlocker(actor, creature, target, game, false);
                    if (!game.getCombat().findGroup(target).getBlockers().contains(creature)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private List<Map<UUID, List<UUID>>> plans(Game game, UUID actor, boolean attack) {
        Player player = game.getPlayer(actor);
        Map<UUID, List<UUID>> options = new LinkedHashMap<>();
        if (attack) {
            for (UUID defender : game.getCombat().getDefenders()) {
                for (Permanent creature : player.getAvailableAttackers(defender, game)) {
                    if (!creature.isAttacking()) {
                        options.computeIfAbsent(creature.getId(), id -> new ArrayList<>()).add(defender);
                    }
                }
            }
        } else {
            for (Permanent blocker : player.getAvailableBlockers(game)) {
                for (CombatGroup group : game.getCombat().getGroups()) {
                    if (actor.equals(group.getDefendingPlayerId()) && !group.getAttackers().isEmpty()
                            && !group.getBlockers().contains(blocker.getId()) && group.canBlock(blocker, game)) {
                        options.computeIfAbsent(blocker.getId(), id -> new ArrayList<>()).add(group.getAttackers().get(0));
                    }
                }
            }
        }

        // Expand each edge once. Different orders of the same set of blocks
        // are equivalent. Keep hold and full deployment even on wide boards.
        List<Map<UUID, List<UUID>>> plans = new ArrayList<>();
        plans.add(Collections.emptyMap());
        Map<UUID, List<UUID>> full = new LinkedHashMap<>();
        for (Map.Entry<UUID, List<UUID>> entry : options.entrySet()) {
            UUID id = entry.getKey();
            Permanent creature = game.getPermanent(id);
            List<UUID> targets = entry.getValue();
            int limit = attack ? 1 : creature.getMaxBlocks() == 0 ? targets.size()
                    : creature.getMaxBlocks() - creature.getBlocking();
            if (limit <= 0) {
                continue;
            }
            List<UUID> spread = new ArrayList<>();
            for (int i = 0; i < Math.min(limit, targets.size()); i++) {
                spread.add(targets.get((full.size() + i) % targets.size()));
            }
            full.put(id, spread);
            for (UUID target : targets) {
                if (plans.size() >= width - 1) {
                    break;
                }
                int count = plans.size();
                for (int i = 0; i < count && plans.size() < width - 1; i++) {
                    Map<UUID, List<UUID>> old = plans.get(i);
                    List<UUID> assigned = old.getOrDefault(id, Collections.emptyList());
                    if (assigned.size() < limit) {
                        Map<UUID, List<UUID>> next = new LinkedHashMap<>(old);
                        List<UUID> updated = new ArrayList<>(assigned);
                        updated.add(target);
                        next.put(id, updated);
                        plans.add(next);
                    }
                }
            }
        }
        if (!full.isEmpty()) {
            plans.remove(full);
            if (attack || plans.size() >= width - 1) {
                plans.add(1, full);
            } else {
                plans.add(full);
            }
        }
        if (!attack && plans.size() < width) {
            // Resolve equal outcomes with the fewest, smallest blockers. On
            // wide boards try the full defense early before the budget expires.
            plans.sort(Comparator.comparingInt((Map<UUID, List<UUID>> plan) -> plan.size())
                    .thenComparingInt(plan -> plan.keySet().stream()
                            .mapToInt(id -> game.getPermanent(id).getPower().getValue()).sum()));
        }
        return plans;
    }
}
