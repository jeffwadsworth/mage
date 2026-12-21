package mage.player.ai;

import mage.abilities.Ability;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.player.ai.MCTSPlayer.NextAction;
import org.apache.log4j.Logger;

import java.util.UUID;

/** Server player for the Computer - monte carlo option. */
public class ComputerPlayerMCTS extends ComputerPlayer {
    private static final Logger logger = Logger.getLogger(ComputerPlayerMCTS.class);
    private final int skill;
    private transient int budgetTurn = -1;
    private transient long remaining;
    private transient boolean reserveUsed;
    private transient long lateReserve;
    private transient long complexityReserve;
    private transient int reserveStep;
    private transient int lastStep = -1;
    private transient int actionsThisStep;
    private transient int intentTurn;
    private transient String attackIntent;

    public ComputerPlayerMCTS(String name, RangeOfInfluence range, int skill) {
        super(name, range);
        setStrategy(StrategicPlan.serverDefaults());
        this.skill = Math.max(1, Math.min(10, skill));
    }

    public ComputerPlayerMCTS(ComputerPlayerMCTS player) {
        super(player);
        skill = player.skill;
    }

    transient ResolutionChoices resolution;

    @Override
    public java.util.List<mage.MageObject> getAvailableManaProducers(Game game) {
        return PriorityNextAction.reserveTap(super.getAvailableManaProducers(game), playerId);
    }

    @Override
    public java.util.List<mage.game.permanent.Permanent> getAvailableManaProducersWithCost(Game game) {
        return PriorityNextAction.reserveTap(super.getAvailableManaProducersWithCost(game), playerId);
    }

    @Override
    public boolean chooseUse(mage.constants.Outcome outcome, String message, String second,
                             String yes, String no, Ability ability, Game game) {
        Boolean value = resolution == null || outcome == mage.constants.Outcome.AIDontUseIt ? null
                : resolution.binary(ability, game, message, second, yes, no);
        return value == null ? super.chooseUse(outcome, message, second, yes, no, ability, game) : value;
    }

    @Override
    public mage.abilities.Mode chooseMode(mage.abilities.Modes modes, Ability ability, Game game) {
        mage.abilities.Mode mode = resolution == null ? null : resolution.mode(modes, ability, game);
        return mode == null ? super.chooseMode(modes, ability, game,
                trial -> new MCTSExecutor(getId(), skill).evaluate(trial)) : mode;
    }

    @Override
    public boolean choose(mage.constants.Outcome outcome, mage.choices.Choice choice, Game game) {
        Boolean selected = PriorityNextAction.chooseCost(choice, getId());
        return selected != null ? selected : (resolution != null && resolution.menu(choice, game))
                || super.choose(outcome, choice, game);
    }

    @Override
    public int announceX(int min, int max, String message, Game game, Ability source, boolean mana) {
        Integer planned = mana ? null : PriorityNextAction.payment(source);
        return planned == null ? super.announceX(min, max, message, game, source, mana)
                : Math.max(min, Math.min(max, planned));
    }

    @Override
    public ComputerPlayerMCTS copy() {
        return new ComputerPlayerMCTS(this);
    }

    private MCTSNodeNextAction chooseMove(Game game, NextAction action) {
        String intent = intentTurn == game.getTurnNum() ? attackIntent : null;
        try {
            if (this instanceof ComputerPlayerFullMC) {
                return FullPlayout.search(game, playerId, action, skill);
            }
            if (strategy == null) {
                return new MCTSExecutor(playerId, skill).search(game, action, intent);
            }
            if (budgetTurn != game.getTurnNum()) {
                budgetTurn = game.getTurnNum();
                remaining = java.util.concurrent.TimeUnit.SECONDS.toNanos(strategy.seconds);
                reserveUsed = false;
                lateReserve = remaining / 3;
                // A separate per-turn pool, unlocked only by branches the engine actually generates.
                complexityReserve = 2 * remaining;
                reserveStep = -1;
            }
            // One bounded extension per player-turn, including long response chains.
            long base = java.util.concurrent.TimeUnit.SECONDS.toNanos(strategy.seconds);
            if (!reserveUsed && (remaining < base / 4
                    || game.getBattlefield().getAllActivePermanents(playerId).size() >= 10)) {
                remaining += base / 2 - lateReserve;
                reserveUsed = true;
            }
            // Protect part of the existing extension from long chains in one step.
            // A later window can still compare actions after the main pool runs out.
            int step = game.getState().getStepNum();
            // Several priority decisions can share a step. Fund small slices
            // independently, with smaller draws before combat. Unused time
            // carries forward, and simulation overruns still count as debt.
            boolean late = !game.getTurnStepType().isBefore(mage.constants.PhaseStep.DECLARE_BLOCKERS);
            if (remaining <= 0) {
                long release = reserveSlice(base, lateReserve, late, reserveStep == step);
                remaining += release;
                lateReserve -= release;
                reserveStep = step;
                if (remaining <= 0 && late && complexityReserve > 0) {
                    long borrow = Math.min(complexityReserve, base / 24);
                    complexityReserve -= borrow;
                    remaining += borrow;
                }
            }
            if (remaining <= 0) {
                if (DecisionLog.enabled(game)) {
                    new DecisionLog(playerId, action).write(game, new MCTSNode(null),
                            java.util.Collections.emptyList(), null, "turn budget exhausted");
                }
                return null;
            }
            long start = System.nanoTime();
            boolean early = game.getTurnStepType() == mage.constants.PhaseStep.UPKEEP
                    || game.getTurnStepType() == mage.constants.PhaseStep.DRAW;
            int share = action != NextAction.PRIORITY ? 2 : early ? 10 : game.getStack().isEmpty() ? 4 : 6;
            long slice = reserveStep == step ? remaining
                    : Math.min(remaining, Math.max(50_000_000L, remaining / share));
            MCTSExecutor search = new MCTSExecutor(playerId, skill, strategy, slice)
                    .withReserve(remaining).withComplexityReserve(complexityReserve);
            try {
                return search.search(game, action, intent);
            } finally {
                long elapsed = System.nanoTime() - start;
                long extra = search.extraUsed(elapsed);
                complexityReserve -= extra;
                remaining -= elapsed - extra;
            }
        } catch (RuntimeException ex) {
            if (isTestMode() && isFastFailInTestMode()) {
                throw ex;
            }
            logger.warn("MCTS could not search " + action + " for " + getName(), ex);
            return null;
        }
    }

    static long reserveSlice(long base, long pool, boolean late, boolean repeat) {
        long slice = base / (late ? 18 : 36);
        return Math.min(pool, repeat ? slice / 2 : slice);
    }

    private boolean executeMove(Game game, MCTSNodeNextAction move, String fallback) {
        boolean logging = DecisionLog.enabled(game);
        String description = "";
        if (logging && move != null) {
            try {
                description = move.describe(game);
            } catch (RuntimeException ignored) {
                description = move.key;
            }
        }
        boolean ok = false;
        boolean completed = false;
        try {
            ok = move != null && move.apply(this, game);
            completed = true;
            return ok;
        } finally {
            if (logging) {
                String result = !completed ? "exception" : ok ? "applied" :
                        (move == null ? "no selection" : "rejected") + " fallback=" + fallback;
                DecisionLog.execution(game, playerId, result + " " + description);
            }
        }
    }

    @Override
    public boolean priority(Game game) {
        game.getState().setPriorityPlayerId(playerId);
        game.firePriorityEvent(playerId);
        if (lastStep != game.getState().getStepNum()) {
            lastStep = game.getState().getStepNum();
            actionsThisStep = 0;
        }
        // A reversible free activation must not keep priority indefinitely.
        if (actionsThisStep < 32) {
            MCTSNodeNextAction move = chooseMove(game, NextAction.PRIORITY);
            if (move instanceof PriorityNextAction && ((PriorityNextAction) move).resolution != null) {
                resolution = ((PriorityNextAction) move).resolution.replay();
            }
            if (move != null && !move.isPass() && executeMove(game, move, "pass")) {
                String planned = ((PriorityNextAction) move).plannedAttack;
                if (planned != null) {
                    attackIntent = planned;
                    intentTurn = game.getTurnNum();
                }
                actionsThisStep++;
                return true;
            }
            if ((move == null || move.isPass()) && DecisionLog.enabled(game)) {
                DecisionLog.execution(game, playerId, move == null ? "no selection fallback=pass" : "pass");
            }
        } else if (DecisionLog.enabled(game)) {
            DecisionLog.execution(game, playerId, "step limit fallback=pass");
        }
        pass(game);
        return false;
    }

    @Override
    public void selectAttackers(Game game, UUID attackingPlayerId) {
        MCTSNodeNextAction move = chooseMove(game, NextAction.SELECT_ATTACKERS);
        attackIntent = null;
        executeMove(game, move, "no further declarations");
    }

    @Override
    public void selectBlockers(Ability source, Game game, UUID defendingPlayerId) {
        MCTSNodeNextAction move = chooseMove(game, NextAction.SELECT_BLOCKERS);
        executeMove(game, move, "no further declarations");
    }
}
