package mage.player.ai;

import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.*;

public class MonteHorizonTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void distinguishUnavailableAlternativesFromDeadlinePasses() {
        assertEquals("no completed alternative to compare", MCTSExecutor.comparisonFailure(false));
        assertEquals("deadline before first comparison", MCTSExecutor.comparisonFailure(true));
    }

    @Test
    public void reserveTimeWithinOriginalDeadline() {
        assertEquals(300, MCTSExecutor.surveyBudget(500, true));
        assertEquals(250, MCTSExecutor.surveyBudget(500, false));
        assertEquals(0, MCTSExecutor.surveyBudget(0, true));
    }

    @Test
    public void shortenBothBranchesUnderPressureOrWithDeepPendingStack() {
        assertEquals(-1, MCTSExecutor.comparisonDepth(0, 10, 600));
        assertEquals(0, MCTSExecutor.comparisonDepth(0, 200, 600));
        assertEquals(5, MCTSExecutor.comparisonDepth(5, 10, 600));
    }

    @Test
    public void avoidLosingOnNextDraw() {
        checkActivation(1, true);
    }

    @Test
    public void keepProductiveActivationWithAnotherDrawAvailable() {
        checkActivation(3, false);
    }

    private void checkActivation(int cards, boolean pass) {
        playerA.getLibrary().clear();
        addCard(LIBRARY, playerA, "Forest", cards);
        addCard(BATTLEFIELD, playerA, "Grist, the Hunger Tide");
        runCode("compare through next main", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            assertEquals(cards, player.getLibrary().size());
            MCTSExecutor search = new MCTSExecutor(player.getId(), 1);
            MCTSNodeNextAction selected = search.search(game, MCTSPlayer.NextAction.PRIORITY);
            assertNotNull(selected);
            assertEquals(pass, selected.isPass());
            assertEquals(cards, player.getLibrary().size());
        });
        setStopAt(1, END_TURN);
        execute();
    }
}
