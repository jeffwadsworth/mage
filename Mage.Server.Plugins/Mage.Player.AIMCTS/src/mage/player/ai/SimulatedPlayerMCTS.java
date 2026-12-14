package mage.player.ai;

import mage.abilities.Ability;
import mage.game.Game;
import mage.game.match.MatchPlayer;
import mage.players.Player;
import mage.players.PlayerImpl;

import java.util.UUID;

/** Routes each decision in a copied game to the same playout, including after rollback. */
public final class SimulatedPlayerMCTS extends MCTSPlayer {
    private final boolean simulated;
    private transient MCTSExecutor search;
    private int actionCount;

    public SimulatedPlayerMCTS(Player original, boolean simulated) {
        super((PlayerImpl) original.getRealPlayer());
        this.simulated = simulated;
        if (original.getMatchPlayer() != null) {
            setMatchPlayer(new MatchPlayer(original.getMatchPlayer(), this));
        }
    }

    private SimulatedPlayerMCTS(SimulatedPlayerMCTS player) {
        super(player);
        simulated = player.simulated;
        search = player.search;
        actionCount = player.actionCount;
    }

    @Override
    public SimulatedPlayerMCTS copy() {
        return new SimulatedPlayerMCTS(this);
    }

    @Override
    public void restore(Player player) {
        if (!(player instanceof SimulatedPlayerMCTS)) {
            throw new IllegalArgumentException("Wrong code usage: can't restore from player class " + player.getClass().getSimpleName());
        }
        super.restore(player);
        SimulatedPlayerMCTS copy = (SimulatedPlayerMCTS) player;
        search = copy.search;
        actionCount = copy.actionCount;
    }

    public boolean isSimulatedPlayer() {
        return simulated;
    }

    public int getActionCount() {
        return actionCount;
    }

    void setSearch(MCTSExecutor search) {
        this.search = search;
    }

    private boolean decide(Game game, NextAction action) {
        setNextAction(action);
        actionCount++;
        if (search == null) {
            game.pause();
            return false;
        }
        return search.decide(this, game, action);
    }

    @Override
    public boolean priority(Game game) {
        return decide(game, NextAction.PRIORITY);
    }

    @Override
    public void selectAttackers(Game game, UUID attackingPlayerId) {
        decide(game, NextAction.SELECT_ATTACKERS);
    }

    @Override
    public void selectBlockers(Ability source, Game game, UUID defendingPlayerId) {
        decide(game, NextAction.SELECT_BLOCKERS);
    }
}
