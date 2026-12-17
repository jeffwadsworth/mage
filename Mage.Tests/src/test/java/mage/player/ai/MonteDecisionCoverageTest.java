package mage.player.ai;

import mage.counters.CounterType;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;

public class MonteDecisionCoverageTest extends CardTestPlayerBaseWithMonteCarloAIHelps {

    @Test
    public void firstComparisonIncludesEveryAction() {
        java.util.List<String> moves = java.util.Arrays.asList("a1", "a2", "a3", "b1", "b2", "c1");
        SearchOrder.distinctFirst(moves, move -> move.charAt(0));
        org.junit.Assert.assertEquals(java.util.Arrays.asList("a1", "b1", "c1", "a2", "a3", "b2"), moves);
    }

    @Test
    public void findWinningContinuationOnWideBoard() {
        setLife(playerB, 26);
        addCard(BATTLEFIELD, playerA, "Elspeth, Sun's Champion");
        addCounters(1, UPKEEP, playerA, "Elspeth, Sun's Champion", CounterType.LOYALTY, 3);
        addCard(BATTLEFIELD, playerA, "Eager Cadet", 16);
        addCard(BATTLEFIELD, playerB, "Grizzly Bears", 5);
        addCard(BATTLEFIELD, playerB, "Skyhunter Skirmisher", 2);
        addCard(BATTLEFIELD, playerB, "Garruk Wildspeaker");
        addCard(BATTLEFIELD, playerA, "Plains", 7);
        addCard(HAND, playerA, "Thraben Inspector");
        addCard(HAND, playerA, "Myr Retriever");
        addCard(HAND, playerA, "Filigree Familiar");
        addCard(HAND, playerA, "Solemn Simulacrum");
        addCard(HAND, playerA, "Plains", 2);
        playerA.setAIPlayer(true);
        setStopAt(1, END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void findSurvivalAmongEquivalentChoices() {
        setLife(playerA, 4);
        addCard(BATTLEFIELD, playerA, "Forest", 9);
        addCard(BATTLEFIELD, playerB, "Plains", 10);
        addCard(BATTLEFIELD, playerA, "Garruk Wildspeaker");
        addCard(BATTLEFIELD, playerB, "Solemn Simulacrum", 1, true);
        addCard(BATTLEFIELD, playerB, "Centaur Courser", 1, true);
        aiPlayPriority(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertPermanentCount(playerA, "Beast Token", 1);
    }

    @Test
    public void compareEveryAlternativeWhenPassingLoses() {
        setLife(playerA, 10);
        addCard(BATTLEFIELD, playerA, "Elspeth, Sun's Champion");
        addCard(BATTLEFIELD, playerA, "Wall of Omens");
        addCard(BATTLEFIELD, playerA, "Solemn Simulacrum");
        addCard(BATTLEFIELD, playerB, "Skyhunter Skirmisher", 1, true);
        addCounters(1, UPKEEP, playerB, "Skyhunter Skirmisher", CounterType.P1P1, 4);
        aiPlayPriority(1, PRECOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertGraveyardCount(playerB, "Skyhunter Skirmisher", 1);
    }

    @Test
    public void preserveBothBodiesAgainstSmallAttack() {
        addCard(BATTLEFIELD, playerA, "Filigree Familiar");
        addCard(BATTLEFIELD, playerA, "Plains", 4, true);
        addCard(BATTLEFIELD, playerA, "Eye of Ojer Taq");
        addCard(HAND, playerA, "Sun Titan");
        addCard(HAND, playerA, "Solemn Simulacrum");
        addCard(HAND, playerA, "Elspeth, Sun's Champion");
        addCard(BATTLEFIELD, playerB, "Auriok Steelshaper");
        addCard(BATTLEFIELD, playerB, "Kor Duelist");
        addCard(BATTLEFIELD, playerB, "Sword of Fire and Ice");
        addCard(BATTLEFIELD, playerB, "Plains", 3, true);
        addCard(HAND, playerB, "Bonesplitter", 2);
        addCard(HAND, playerB, "Short Sword");
        addCard(HAND, playerB, "Sword of Fire and Ice");
        attack(1, playerA, "Filigree Familiar");
        aiPlayStep(1, DECLARE_BLOCKERS, playerB);
        setStopAt(1, END_TURN);
        execute();
        assertLife(playerB, 18);
        assertPermanentCount(playerB, "Kor Duelist", 1);
        assertPermanentCount(playerB, "Auriok Steelshaper", 1);
    }
}
