package mage.player.ai;

import mage.constants.PhaseStep;
import mage.game.Game;
import mage.player.ai.MCTSPlayer.NextAction;
import mage.players.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Compare immediate combat outcomes on copies of the same hidden-information sample. */
final class CombatProbe {
    private final MCTSExecutor search;
    private final UUID actor;
    private final Game initial;
    private final long start;
    private final long allowance;
    private int remaining = 48;
    private int decisions;
    private boolean complete;
    private boolean blocked;
    private int blockIndex;
    private int trickIndex;
    private int blockCount;
    private int truncatedCapacity;
    private int trickCount;
    private String reply;
    private boolean lost;
    private final Map<String, Double> scores = new HashMap<>();
    private double baseline = Double.NaN;
    private boolean finished;

    MCTSNodeNextAction findFinish(List<MCTSNodeNextAction> moves) {
        UUID defender = initial.getOpponents(actor, true).iterator().next();
        int life = initial.getPlayer(defender).getLife();
        if (moves.size() >= MCTSNextActionFactory.MAX_ACTIONS
                && initial.getBattlefield().getAllActivePermanents(actor).stream()
                .mapToInt(p -> Math.max(0, p.getPower().getValue())).sum() < life) {
            return null;
        }
        List<SelectAttackersNextAction> candidates = new ArrayList<>();
        for (MCTSNodeNextAction move : moves) {
            SelectAttackersNextAction attack = (SelectAttackersNextAction) move;
            if (attack.size() > 0 && attack.powerAgainst(initial, defender) >= life) {
                candidates.add(attack);
            }
        }
        // Prefer compact declarations with the same pressure. Extra assignments
        // can multiply the reply space without changing the result.
        candidates.sort(java.util.Comparator.comparingInt((SelectAttackersNextAction attack) ->
                attack.powerAgainst(initial, defender)).reversed().thenComparingInt(SelectAttackersNextAction::size));
        for (SelectAttackersNextAction attack : candidates) {
            if (expired() || remaining <= 0) {
                break;
            }
            if (winsAgainstReplies(attack, defender, life)) {
                return attack;
            }
        }
        return null;
    }

    private boolean winsAgainstReplies(SelectAttackersNextAction attack, UUID defender, int life) {
        int replies = 1;
        java.util.Set<String> tested = new java.util.HashSet<>();
        for (int i = 0; i < replies; i++) {
            if (play(attack, i, -1) != 1 || expired() || blockCount < 1 || !tested.add(reply)) {
                return false;
            }
            if (truncatedCapacity >= 0) {
                // A sample alone cannot establish a finish. Give the opponent
                // perfect coverage of the largest contributions, even if those
                // assignments are not jointly legal. Still check spread replies
                // in the engine for consequences outside this estimate.
                if (i != 0 || attack.powerAgainst(initial, defender, truncatedCapacity) < life) {
                    return false;
                }
                int count = blockCount;
                int samples = Math.min(5, count);
                for (int j = 1; j < samples; j++) {
                    if (play(attack, j * (count - 1) / (samples - 1), -1) != 1
                            || expired() || blockCount != count || !tested.add(reply)) {
                        return false;
                    }
                }
                return true;
            }
            if (blockCount - i - 1 > remaining || (i > 0 && replies != blockCount)) {
                return false;
            }
            replies = blockCount;
        }
        return true;
    }

    boolean improved(String key) {
        return scores.containsKey(key) && scores.get(key) > baseline;
    }

    String bestAttack(List<MCTSNodeNextAction> moves, UUID required) {
        prioritize(moves);
        for (MCTSNodeNextAction move : moves) {
            if (improved(move.key) && (required == null
                    || ((SelectAttackersNextAction) move).includes(required))) {
                return move.key;
            }
        }
        // Empty means a completed search found no profitable attack.
        return finished ? "" : null;
    }

    // Compare declarations through combat damage. Partial probes only supply
    // ordering information, never a claim that an untested line is safe.
    void defend(List<MCTSNodeNextAction> moves) {
        List<MCTSNodeNextAction> order = new ArrayList<>(moves);
        order.sort(java.util.Comparator.comparingInt(m -> ((SelectBlockersNextAction) m).size()));
        for (MCTSNodeNextAction move : order) {
            if (expired() || remaining <= 0) {
                break;
            }
            double value = play(move, 0, -1);
            if (!Double.isNaN(value)) {
                scores.put(move.key, value);
                if (((SelectBlockersNextAction) move).size() == 0) {
                    baseline = value;
                }
            }
        }
        finished = scores.size() == moves.size();
        prioritize(moves);
    }

    void prioritize(List<MCTSNodeNextAction> moves) {
        if (!Double.isNaN(baseline)) {
            moves.sort(java.util.Comparator.comparingDouble(m -> -scores.getOrDefault(m.key, baseline)));
        }
    }

    boolean preferred(MCTSNodeNextAction first, MCTSNodeNextAction second) {
        Double a = scores.get(first.key);
        Double b = scores.get(second.key);
        return a != null && b != null && a > b;
    }

    double adjust(MCTSNodeNextAction move, double value) {
        Double tactical = scores.get(move.key);
        if (tactical == null || value == 1 || value == 0) {
            return value;
        }
        if (tactical == 0 || tactical == 1) {
            return tactical;
        }
        // Give a complete comparison more weight than a noisy rollout.
        double weight = finished ? 0.8 : 0.45;
        return (1 - weight) * value + weight * tactical;
    }


    CombatProbe(MCTSExecutor search, UUID actor, Game initial, long start, long allowance) {
        this.search = search;
        this.actor = actor;
        this.initial = initial;
        this.start = start;
        this.allowance = allowance;
    }

    private boolean expired() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - start >= allowance;
    }

    void screen(List<MCTSNodeNextAction> moves, Map<String, String> replies) {
        SelectAttackersNextAction hold = (SelectAttackersNextAction) moves.get(0);
        if (hold.size() != 0 || !initial.getCombat().getGroups().isEmpty()) {
            return;
        }
        baseline = play(hold, 0, -1);
        if (Double.isNaN(baseline)) {
            return;
        }
        scores.put(hold.key, baseline);
        // Inspect the full attack first even when the number of subsets is large.
        List<MCTSNodeNextAction> order = new ArrayList<>(moves.subList(1, moves.size()));
        if (!order.isEmpty()) {
            order.add(0, order.remove(order.size() - 1));
        }
        boolean allScored = true;
        for (MCTSNodeNextAction candidate : order) {
            SelectAttackersNextAction attack = (SelectAttackersNextAction) candidate;
            boolean noPower = !attack.hasPower(initial);
            double worst = Double.POSITIVE_INFINITY;
            int count = 1;
            for (int i = 0; i < count; i++) {
                double value = play(attack, i, -1);
                if (expired() || remaining < 0) {
                    return;
                }
                count = Math.min(12, blockCount);
                if (Double.isNaN(value)) {
                    continue;
                }
                String defense = reply;
                boolean casualty = lost;
                // Give a losing line a chance to recover with a legal post-block play.
                int tricks = Math.min(6, trickCount);
                for (int j = 0; (casualty || noPower) && value <= baseline && j < tricks; j++) {
                    double improved = play(attack, i, j);
                    if (Double.isNaN(improved)) {
                        return;
                    }
                    if (improved > value || (improved == value && !lost)) {
                        value = improved;
                        casualty = lost;
                    }
                }
                if (value < worst) {
                    worst = value;
                    replies.put(attack.key, defense);
                }
                // Zero power can still pay off through attack triggers, pumps
                // or alternate damage assignment. Require an actual payoff.
                if (noPower && value <= baseline && value < 1) {
                    search.note(initial, attack, "no payoff for zero-power attack");
                    moves.remove(attack);
                    break;
                }
                if (reject(casualty, value, baseline)) {
                    search.note(initial, attack, String.format(java.util.Locale.ROOT,
                            "reject loss %.4f vs hold %.4f", value, baseline));
                    moves.remove(attack);
                    break;
                }
            }
            if (worst != Double.POSITIVE_INFINITY && blockCount <= 12) {
                scores.put(attack.key, worst);
            } else {
                allScored = false;
            }
        }
        finished = allScored;
    }

    static boolean reject(boolean casualty, double defended, double hold) {
        return casualty && defended <= hold && defended < 1;
    }

    double counterScore(List<MCTSNodeNextAction> attacks) {
        double worst = 1;
        for (MCTSNodeNextAction attack : attacks) {
            double best = -1;
            int count = 1;
            for (int i = 0; i < count; i++) {
                double result = play(attack, i, -1);
                if (expired() || remaining < 0 || Double.isNaN(result)
                        || blockCount >= MCTSNextActionFactory.MAX_ACTIONS || blockCount < 1) {
                    return Double.NaN;
                }
                if (i != 0 && count != blockCount) {
                    return Double.NaN;
                }
                count = blockCount;
                best = Math.max(best, result);
            }
            worst = Math.min(worst, best);
            if (worst == 0) {
                break;
            }
        }
        return worst;
    }

    private double play(MCTSNodeNextAction attack, int block, int trick) {
        if (--remaining < 0 || expired()) {
            return Double.NaN;
        }
        search.countProbe();
        Game game = initial.createSimulationForAI();
        game.setGameOptions(initial.getOptions().copy());
        blockIndex = block;
        trickIndex = trick;
        decisions = trickCount = 0;
        blockCount = 1;
        truncatedCapacity = -1;
        blocked = complete = false;
        reply = null;
        if (!attack.apply(game.getPlayer(actor), game)) {
            return Double.NaN;
        }
        if (attack instanceof SelectBlockersNextAction
                && !validBlocks(game, game.getPlayer(actor))) {
            return Double.NaN;
        }
        game.pause();
        game.resume();
        if ((!complete && !game.checkIfGameIsOver()) || game.getTotalErrorsCount() != initial.getTotalErrorsCount()) {
            return Double.NaN;
        }
        lost = attack instanceof SelectAttackersNextAction
                && ((SelectAttackersNextAction) attack).lostAttacker(game);
        double value = search.evaluate(game);
        if (attack instanceof SelectAttackersNextAction && actor.equals(search.actorId())
                && value > 0 && value < 1 && !game.checkIfGameIsOver()) {
            // Charge for giving up the last available defense only after
            // seeing which threats and blockers survive these assignments.
            value = Math.max(0.001, value - MCTSExecutor.lostCoverage(initial, game, actor));
        }
        return value;
    }

    static boolean validBlocks(Game game, Player player) {
        return game.getCombat().checkBlockRestrictions(player, game)
                && game.getCombat().checkBlockRequirementsAfter(player, player, game)
                && game.getCombat().checkBlockRestrictionsAfter(player, player, game);
    }

    boolean decide(MCTSPlayer player, Game game, NextAction decision) {
        PhaseStep step = game.getTurnStepType();
        if (expired() || ++decisions > 64 || game.getTurnNum() != initial.getTurnNum()
                || decision == NextAction.SELECT_ATTACKERS) {
            game.pause();
            return false;
        }
        if ((step == PhaseStep.POSTCOMBAT_MAIN || step == PhaseStep.END_TURN) && game.getStack().isEmpty()) {
            complete = true;
            game.pause();
            return false;
        }
        if (decision == NextAction.SELECT_BLOCKERS) {
            List<MCTSNodeNextAction> options = SelectBlockersNextAction.choices(player, game, capacity -> truncatedCapacity = capacity);
            blockCount = options.size();
            if (!blocked && blockIndex < blockCount) {
                blocked = true;
                MCTSNodeNextAction choice = options.get(blockIndex);
                reply = choice.key;
                if (choice.apply(player, game) && validBlocks(game, player)) {
                    return true;
                }
            }
            game.pause();
            return false;
        }
        if (blocked && step == PhaseStep.DECLARE_BLOCKERS && actor.equals(player.getId())
                && game.getStack().isEmpty()) {
            blocked = false;
            List<MCTSNodeNextAction> options = PriorityNextAction.choices(player, game);
            options.removeIf(m -> m.isPass() || ((PriorityNextAction) m).shouldHold(game));
            trickCount = options.size();
            if (trickIndex >= 0 && trickIndex < trickCount) {
                return options.get(trickIndex).apply(player, game);
            }
        }
        player.pass(game);
        return false;
    }
}
