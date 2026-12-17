package mage.player.ai;

import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.List;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.*;

public class MonteProgressTest extends CardTestPlayerBaseWithMonteCarloAIHelps {

    @Test
    public void retainLaterActionsWhenEarlierActionHasManyTargets() {
        // Each spell alone has enough X/target pairs to fill the search.
        addCard(BATTLEFIELD, playerA, "Mountain", 10);
        addCard(BATTLEFIELD, playerB, "Grizzly Bears", 8);
        addCard(HAND, playerA, "Banefire");
        addCard(HAND, playerA, "Blaze");
        runCode("compare choices before truncation", 1, POSTCOMBAT_MAIN, playerA, (info, player, game) -> {
            MCTSExecutor search = new MCTSExecutor(player.getId(), 3);
            mage.game.Game sim = search.sample(game);
            List<MCTSNodeNextAction> moves = PriorityNextAction.choices((MCTSPlayer) sim.getPlayer(player.getId()), sim);
            assertTrue(moves.size() <= MCTSNextActionFactory.MAX_ACTIONS);
            assertTrue(moves.stream().anyMatch(MCTSNodeNextAction::isPass));
            assertTrue(moves.stream().anyMatch(m -> m.describe(sim).contains("Banefire")));
            assertTrue(moves.stream().anyMatch(m -> m.describe(sim).contains("Blaze")));
        });
        setStopAt(1, END_TURN);
        execute();
    }

    @Test
    public void reserveTimeForFreshPairsOnWideBoards() {
        List<MCTSNodeNextAction> moves = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) {
            moves.add(new PriorityNextAction(java.util.UUID.randomUUID(), new mage.abilities.common.PassAbility()));
        }
        AdaptiveSearch wide = new AdaptiveSearch(moves);
        AdaptiveSearch narrow = new AdaptiveSearch(moves.subList(0, 4));
        assertEquals(450L, wide.surveyBudget(900L));
        assertEquals(600L, narrow.surveyBudget(900L));
        wide.record(moves.get(1), 0.573, 0.471, 1);
        wide.finish(450, 1);
        assertEquals(java.util.Arrays.asList(moves.get(0), moves.get(1)), wide.confirmations());
    }

    @Test
    public void developInsteadOfPassingOnCrowdedBoard() {
        setLife(playerB, 7);
        addCard(BATTLEFIELD, playerA, "Forest", 5);
        addCard(BATTLEFIELD, playerA, "Centaur Courser");
        addCard(BATTLEFIELD, playerA, "Garruk Wildspeaker");
        addCard(HAND, playerA, "Forest");
        addCard(HAND, playerA, "Llanowar Elves");
        addCard(HAND, playerA, "Blanchwood Armor");
        addCard(HAND, playerA, "Rancor");
        addCard(BATTLEFIELD, playerB, "Plains", 9, true);
        addCard(BATTLEFIELD, playerB, "Filigree Familiar");
        addCard(BATTLEFIELD, playerB, "Solemn Simulacrum");
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertPermanentCount(playerA, "Llanowar Elves", 1);
    }

    @Test
    public void consistentGainsSurviveScoreCompression() {
        AdaptiveSearch.Evidence strong = new AdaptiveSearch.Evidence();
        AdaptiveSearch.Evidence weak = new AdaptiveSearch.Evidence();
        AdaptiveSearch.Evidence flat = new AdaptiveSearch.Evidence();
        for (int i = 0; i < 22; i++) {
            strong.compare(0.9396, 0.935);
            weak.compare(0.065, 0.0604);
            flat.compare(0.935, 0.935);
        }
        assertTrue(strong.supportsSpending());
        assertTrue(weak.supportsSpending());
        assertFalse(flat.supportsSpending());
    }

    @Test
    public void uncertainGainsStillRequireConfirmation() {
        AdaptiveSearch.Evidence e = new AdaptiveSearch.Evidence();
        e.compare(0.9396, 0.935);
        e.compare(0.9396, 0.935);
        assertFalse(e.supportsSpending());
        e.compare(0.93, 0.935);
        assertFalse(e.supportsSpending());
    }

    @Test
    public void noPointlessUntapCycle() {
        addCard(BATTLEFIELD, playerA, "Basalt Monolith");
        addCard(BATTLEFIELD, playerA, "Wastes", 3);
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertTrue(currentGame.getBattlefield().getAllActivePermanents(playerA.getId()).stream()
                .noneMatch(p -> p.isTapped()));
    }

    @Test
    public void doNotPayForExpiredOpportunity() {
        addCard(BATTLEFIELD, playerA, "Dread Shade");
        addCard(BATTLEFIELD, playerA, "Swamp", 3);
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertTrue(currentGame.getBattlefield().getAllActivePermanents(playerA.getId()).stream()
                .noneMatch(p -> p.isTapped()));
    }

    @Test
    public void spendForWinningAttack() {
        setLife(playerB, 5);
        addCard(BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(BATTLEFIELD, playerA, "Forest");
        addCard(HAND, playerA, "Giant Growth");
        playerA.setAIPlayer(true);
        setStopAt(1, END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void variablePaymentWins() {
        setLife(playerB, 4);
        addCard(BATTLEFIELD, playerA, "Mountain", 5);
        addCard(HAND, playerA, "Fireball");
        playerA.setAIPlayer(true);
        setStopAt(1, END_TURN);
        execute();
        assertWonTheGame(playerA);
    }
}
