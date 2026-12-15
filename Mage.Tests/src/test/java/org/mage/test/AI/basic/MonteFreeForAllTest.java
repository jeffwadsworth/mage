package org.mage.test.AI.basic;

import mage.constants.MultiplayerAttackOption;
import mage.constants.PhaseStep;
import mage.constants.RangeOfInfluence;
import mage.constants.Zone;
import mage.game.FreeForAll;
import mage.game.Game;
import mage.game.GameException;
import mage.game.mulligan.MulliganType;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.io.FileNotFoundException;

public class MonteFreeForAllTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Override
    protected Game createNewGameAndPlayers() throws GameException, FileNotFoundException {
        Game game = new FreeForAll(MultiplayerAttackOption.MULTIPLE, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 20, 7);
        playerA = createPlayer(game, "PlayerA");
        playerB = createPlayer(game, "PlayerB");
        playerC = createPlayer(game, "PlayerC");
        return game;
    }

    @Test
    public void protectHarpyAfterObserverConcedes() {
        addCard(Zone.BATTLEFIELD, playerA, "Ravenous Harpy");
        addCard(Zone.BATTLEFIELD, playerA, "Memnite");
        addCard(Zone.BATTLEFIELD, playerB, "Victory's Herald");
        concede(1, PhaseStep.PRECOMBAT_MAIN, playerC);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertTapped("Ravenous Harpy", false);
        assertLife(playerB, 20);
    }
}
