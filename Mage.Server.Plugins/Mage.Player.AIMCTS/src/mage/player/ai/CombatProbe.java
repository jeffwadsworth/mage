package mage.player.ai;

import mage.constants.PhaseStep;
import mage.game.Game;
import mage.player.ai.MCTSPlayer.NextAction;

import java.util.ArrayList;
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
    private int trickCount;
    private String reply;
    private boolean lost;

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
        double baseline = play(hold, 0, -1);
        if (Double.isNaN(baseline)) {
            return;
        }
        // Inspect the full attack first even when the number of subsets is large.
        List<MCTSNodeNextAction> order = new ArrayList<>(moves.subList(1, moves.size()));
        order.add(0, order.remove(order.size() - 1));
        for (MCTSNodeNextAction candidate : order) {
            SelectAttackersNextAction attack = (SelectAttackersNextAction) candidate;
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
                for (int j = 0; casualty && value <= baseline && j < tricks; j++) {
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
                if (reject(casualty, value, baseline)) {
                    moves.remove(attack);
                    break;
                }
            }
        }
    }

    static boolean reject(boolean casualty, double defended, double hold) {
        return casualty && defended <= hold && defended < 1;
    }

    private double play(SelectAttackersNextAction attack, int block, int trick) {
        if (--remaining < 0 || expired()) {
            return Double.NaN;
        }
        Game game = initial.createSimulationForAI();
        game.setGameOptions(initial.getOptions().copy());
        blockIndex = block;
        trickIndex = trick;
        decisions = trickCount = 0;
        blockCount = 1;
        blocked = complete = false;
        reply = null;
        if (!attack.apply(game.getPlayer(actor), game)) {
            return Double.NaN;
        }
        game.pause();
        game.resume();
        if ((!complete && !game.checkIfGameIsOver()) || game.getTotalErrorsCount() != initial.getTotalErrorsCount()) {
            return Double.NaN;
        }
        lost = attack.lostAttacker(game);
        return search.evaluate(game);
    }

    boolean decide(MCTSPlayer player, Game game, NextAction decision) {
        PhaseStep step = game.getTurnStepType();
        if (expired() || ++decisions > 64 || game.getTurnNum() != initial.getTurnNum()
                || decision == NextAction.SELECT_ATTACKERS) {
            game.pause();
            return false;
        }
        if (step == PhaseStep.POSTCOMBAT_MAIN || step == PhaseStep.END_TURN) {
            complete = true;
            game.pause();
            return false;
        }
        if (decision == NextAction.SELECT_BLOCKERS) {
            List<MCTSNodeNextAction> options = SelectBlockersNextAction.choices(player, game);
            blockCount = options.size();
            if (!blocked && blockIndex < blockCount) {
                blocked = true;
                MCTSNodeNextAction choice = options.get(blockIndex);
                reply = choice.key;
                if (choice.apply(player, game) && game.getCombat().checkBlockRestrictions(player, game)
                        && game.getCombat().checkBlockRequirementsAfter(player, player, game)
                        && game.getCombat().checkBlockRestrictionsAfter(player, player, game)) {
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
