package mage.player.ai;

import mage.constants.PhaseStep;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.player.ai.MCTSPlayer.NextAction;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Compare holding with committing blockers. No new spells are assumed on either side. */
final class Counterattack {
    private final MCTSExecutor search;
    private final Game initial;
    private final UUID actor;
    private final UUID rival;
    private final long start;
    private final long limit;
    private int steps;
    private boolean ready;
    private boolean passedWindow;

    Counterattack(MCTSExecutor search, Game game, UUID actor, long start, long limit) {
        this.search = search;
        initial = game;
        this.actor = actor;
        rival = game.getOpponents(actor, true).iterator().next();
        this.start = start;
        this.limit = limit;
    }

    private boolean expired() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - start >= limit;
    }

    void screen(List<MCTSNodeNextAction> moves, NextAction decision) {
        if (!initial.getStack().isEmpty() || moves.size() < 2 || decision == NextAction.SELECT_BLOCKERS
                || (!actor.equals(initial.getActivePlayerId())
                && !initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS))) {
            return;
        }
        int power = 0;
        for (Permanent p : initial.getBattlefield().getAllActivePermanents(rival)) {
            if (p.isCreature(initial)) {
                power += Math.max(0, p.getPower().getValue());
            }
        }
        int life = initial.getPlayer(actor).getLife();
        if (power == 0 || power * 2 < life) {
            return;
        }
        MCTSNodeNextAction hold = moves.stream().filter(m -> m.isPass()
                || m instanceof SelectAttackersNextAction && ((SelectAttackersNextAction) m).size() == 0)
                .findFirst().orElse(null);
        if (hold == null) {
            return;
        }
        List<MCTSNodeNextAction> alternatives = new ArrayList<>();
        for (MCTSNodeNextAction move : moves) {
            if (move == hold) {
                continue;
            }
            alternatives.add(move);
        }
        if (alternatives.isEmpty()) {
            return;
        }
        double safe = exposure(hold);
        if (Double.isNaN(safe)) {
            return;
        }
        List<MCTSNodeNextAction> losing = new ArrayList<>();
        MCTSNodeNextAction best = hold;
        double highest = safe;
        if (safe == 0) {
            losing.add(hold);
        }
        for (MCTSNodeNextAction move : alternatives) {
            if (expired()) {
                break;
            }
            // Once the baseline loses, compare every alternative within
            // budget, even those the preliminary estimate considered safe.
            if (safe > 0 && move instanceof PriorityNextAction) {
                PriorityNextAction option = (PriorityNextAction) move;
                Permanent p = initial.getPermanent(option.ability().getSourceId());
                if (power < life && !option.spendsResources() && (p == null || !p.isCreature(initial))) {
                    continue;
                }
            }
            double value = exposure(move);
            if (value == 0) {
                losing.add(move);
            } else if (value > 0 && value < safe) {
                search.defensiveCost(move, Math.min(0.12, (safe - value) * 0.5));
            }
            if (value > highest) {
                highest = value;
                best = move;
            }
        }
        if (highest > 0) {
            for (MCTSNodeNextAction move : losing) {
                search.note(initial, move, "allows lethal counterattack with survival available");
                if (safe > 0) {
                    moves.remove(move);
                } else {
                    // Retain pass as the common paired baseline even when
                    // lethal. Override statistical ties only on proven losses.
                    search.survival(move, best);
                }
            }
        }
    }

    // A missing result is unknown, never a loss. A zero requires a terminal
    // defeat for every enumerated legal block against the same attack.
    private double exposure(MCTSNodeNextAction move) {
        if (expired()) {
            return Double.NaN;
        }
        search.countProbe();
        Game next = initial.createSimulationForAI();
        next.setGameOptions(initial.getOptions().copy());
        ready = false;
        passedWindow = false;
        steps = 0;
        if (!move.apply(next.getPlayer(actor), next)) {
            return Double.NaN;
        }
        next.pause();
        next.resume();
        if (expired() || next.getTotalErrorsCount() != initial.getTotalErrorsCount()) {
            return Double.NaN;
        }
        if (passedWindow || next.checkIfGameIsOver()) {
            return search.evaluate(next);
        }
        if (!ready || !next.getCombat().getGroups().isEmpty()) {
            return Double.NaN;
        }
        List<MCTSNodeNextAction> attacks = SelectAttackersNextAction.choices((MCTSPlayer) next.getPlayer(rival), next);
        if (attacks.size() >= MCTSNextActionFactory.MAX_ACTIONS) {
            return Double.NaN;
        }
        return search.counterScore(next, rival, attacks, start, limit);
    }

    boolean decide(MCTSPlayer player, Game game, NextAction decision) {
        if (expired() || ++steps > 96 || game.getTurnNum() > initial.getTurnNum() + 1) {
            game.pause();
            return false;
        }
        if (decision == NextAction.SELECT_ATTACKERS && rival.equals(player.getId())) {
            ready = true;
            game.pause();
            return false;
        }
        // The engine can skip the decision entirely. Reaching the next
        // window is a completed observation, unlike a timeout.
        if (decision == NextAction.PRIORITY && rival.equals(game.getActivePlayerId())
                && initial.getTurnNum() < game.getTurnNum()
                && (game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN
                || game.getTurnStepType() == PhaseStep.END_TURN)) {
            passedWindow = true;
            game.pause();
            return false;
        }
        if (decision == NextAction.PRIORITY) {
            player.pass(game);
        } else if (decision == NextAction.SELECT_BLOCKERS && !CombatProbe.validBlocks(game, player)) {
            game.pause();
        }
        return false;
    }
}
