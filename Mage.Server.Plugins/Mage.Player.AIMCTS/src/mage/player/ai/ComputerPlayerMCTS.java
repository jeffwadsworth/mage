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
            if (strategy == null) {
                return new MCTSExecutor(playerId, skill).search(game, action, intent);
            }
            if (budgetTurn != game.getTurnNum()) {
                budgetTurn = game.getTurnNum();
                remaining = java.util.concurrent.TimeUnit.SECONDS.toNanos(strategy.seconds);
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
            long slice = Math.min(remaining, Math.max(50_000_000L, remaining / share));
            try {
                return new MCTSExecutor(playerId, skill, strategy, slice).search(game, action, intent);
            } finally {
                remaining -= System.nanoTime() - start;
            }
        } catch (RuntimeException ex) {
            if (isTestMode() && isFastFailInTestMode()) {
                throw ex;
            }
            logger.warn("MCTS could not search " + action + " for " + getName(), ex);
            return null;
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
            if (move != null && !move.isPass() && move.apply(this, game)) {
                String planned = ((PriorityNextAction) move).plannedAttack;
                if (planned != null) {
                    attackIntent = planned;
                    intentTurn = game.getTurnNum();
                }
                actionsThisStep++;
                return true;
            }
        }
        pass(game);
        return false;
    }

    @Override
    public void selectAttackers(Game game, UUID attackingPlayerId) {
        MCTSNodeNextAction move = chooseMove(game, NextAction.SELECT_ATTACKERS);
        attackIntent = null;
        if (move != null) {
            move.apply(this, game);
        }
    }

    @Override
    public void selectBlockers(Ability source, Game game, UUID defendingPlayerId) {
        MCTSNodeNextAction move = chooseMove(game, NextAction.SELECT_BLOCKERS);
        if (move != null) {
            move.apply(this, game);
        }
    }
}
