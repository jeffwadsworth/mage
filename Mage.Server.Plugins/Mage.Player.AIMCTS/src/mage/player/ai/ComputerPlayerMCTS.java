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
    private transient int lastStep = -1;
    private transient int actionsThisStep;

    public ComputerPlayerMCTS(String name, RangeOfInfluence range, int skill) {
        super(name, range);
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
        try {
            return new MCTSExecutor(playerId, skill).search(game, action);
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
