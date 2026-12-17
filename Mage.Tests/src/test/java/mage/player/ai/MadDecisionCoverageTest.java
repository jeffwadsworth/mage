package mage.player.ai;

import mage.counters.CounterType;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;

public class MadDecisionCoverageTest extends CardTestPlayerBaseWithAIHelps {

    @Test
    public void findWinningActionAmongTargetVariants() {
        setLife(playerA, 2);
        setLife(playerB, 12);
        addCard(BATTLEFIELD, playerA, "Garruk Wildspeaker");
        addCounters(1, UPKEEP, playerA, "Garruk Wildspeaker", CounterType.LOYALTY, 1);
        addCard(BATTLEFIELD, playerA, "Llanowar Elves");
        addCard(BATTLEFIELD, playerA, "Gladecover Scout");
        addCounters(1, UPKEEP, playerA, "Gladecover Scout", CounterType.P1P1, 4);
        addCard(BATTLEFIELD, playerB, "Kor Duelist", 2, true);
        addCard(BATTLEFIELD, playerB, "Plains", 4, true);
        addCard(BATTLEFIELD, playerA, "Forest", 4);
        addCard(HAND, playerA, "Garruk Wildspeaker");
        addCard(HAND, playerA, "Rancor");
        playerA.setAIPlayer(true);
        setStopAt(1, END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void preserveLongerSequence() {
        addCard(BATTLEFIELD, playerA, "Forest", 3);
        addCard(HAND, playerA, "Forest", 3);
        addCard(HAND, playerA, "Garruk Wildspeaker");
        addCard(HAND, playerA, "Gladecover Scout");
        addCard(BATTLEFIELD, playerB, "Plains", 5);
        addCard(BATTLEFIELD, playerB, "Wall of Omens");
        addCard(BATTLEFIELD, playerA, "Gladecover Scout", 2);
        addCard(BATTLEFIELD, playerB, "Filigree Familiar");
        addCard(BATTLEFIELD, playerB, "Solemn Simulacrum");
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertPermanentCount(playerA, "Garruk Wildspeaker", 1);
        // The AI can also make a larger token instead of deploying the Scout.
        org.junit.Assert.assertTrue(currentGame.getBattlefield().getAllActivePermanents(playerA.getId()).stream()
                .filter(p -> p.isCreature(currentGame)).count() > 2);
    }
}
