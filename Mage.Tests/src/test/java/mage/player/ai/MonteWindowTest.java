package mage.player.ai;

import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.*;

public class MonteWindowTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void nestedReviewLeavesRoomForPairedTrials() {
        assertEquals(450, MCTSExecutor.followUpLimit(900, 64));
        assertEquals(900, MCTSExecutor.followUpLimit(900, 2));
        assertEquals(375, MCTSExecutor.nestedLimit(900, 300));
        assertEquals(900, MCTSExecutor.nestedLimit(900, 901));
    }

    @Test
    public void largeLeadsAndDeficitsStillDistinguishProgress() {
        for (double initial : new double[]{-90, 90}) {
            double offset = MCTSExecutor.offsetFor(initial);
            double before = MCTSExecutor.heuristic(initial, offset);
            double after = MCTSExecutor.heuristic(initial + 4, offset);
            assertTrue(after - before > 0.025);
            assertTrue(before > 0 && after < 1);
        }
        assertEquals(0, MCTSExecutor.offsetFor(8), 0);
    }

    @Test
    public void requireIndependentEvidenceForDeadlineFallback() {
        addCard(BATTLEFIELD, playerA, "Steel Overseer");
        runCode("resolution evidence", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MCTSExecutor search = new MCTSExecutor(player.getId(), 1);
            mage.game.Game sim = search.sample(game);
            PriorityNextAction action = (PriorityNextAction) PriorityNextAction.choices(
                    (MCTSPlayer) sim.getPlayer(player.getId()), sim).stream()
                    .filter(move -> !move.isPass()).findFirst().get();
            assertFalse(search.verifiedFallback(action, sim));
            search.verifiedGain(action);
            assertTrue(search.verifiedFallback(action, sim));
        });
        setStopAt(1, END_TURN);
        execute();
    }

    @Test
    public void developEvenWithManyTargetCombinationsAndALargeLead() {
        addCard(BATTLEFIELD, playerA, "Garruk Wildspeaker");
        addCard(BATTLEFIELD, playerA, "Forest", 4);
        addCard(BATTLEFIELD, playerA, "Dungrove Elder", 3);
        addCard(BATTLEFIELD, playerB, "Plains", 12);
        addCard(BATTLEFIELD, playerB, "Grizzly Bears", 4);
        addCard(HAND, playerA, "Forest", 5);
        aiPlayStep(1, PRECOMBAT_MAIN, playerA);
        setStopAt(1, BEGIN_COMBAT);
        execute();
        assertPermanentCount(playerA, "Forest", 5);
    }
}
