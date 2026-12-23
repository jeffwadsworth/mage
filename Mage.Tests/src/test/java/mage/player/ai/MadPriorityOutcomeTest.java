package mage.player.ai;

import mage.abilities.common.PassAbility;
import mage.player.ai.score.GameStateEvaluator2;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.*;

public class MadPriorityOutcomeTest extends CardTestPlayerBaseWithAIHelps {

    private MadTurnSearch.Result search(mage.game.Game game, java.util.UUID actor, int nodes, int depth) {
        MadTurnSearch worker = new MadTurnSearch(actor, nodes,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(10), false, Collections.emptyMap());
        worker.enableAnalysis();
        mage.game.Game sim = game.createSimulationForAI();
        sim.setGameOptions(game.getOptions().copy());
        worker.search(sim, null, depth);
        assertNotNull(worker.best());
        return worker.best();
    }

    @Test
    public void takeExistingWinWithoutExilingAnAttacker() {
        addCard(BATTLEFIELD, playerA, "Sacred Foundry");
        addCard(BATTLEFIELD, playerA, "Stomping Ground");
        addCard(BATTLEFIELD, playerA, "Wild Nacatl", 2);
        addCard(BATTLEFIELD, playerA, "Gaddock Teeg");
        addCard(BATTLEFIELD, playerB, "Inkmoth Nexus");
        addCard(BATTLEFIELD, playerB, "Island");
        addCard(HAND, playerA, "Path to Exile", 2);
        setLife(playerB, 5);
        runCode("preserve the board", 1, BEGIN_COMBAT, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 4, 2);
            assertTrue(best.play instanceof PassAbility);
            assertEquals(GameStateEvaluator2.WIN_GAME_SCORE, best.value);
        });
        setStopAt(1, POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void keepWinningAttackAfterDeclaration() {
        addCard(BATTLEFIELD, playerA, "Plains");
        addCard(BATTLEFIELD, playerA, "Mountain");
        addCard(BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(BATTLEFIELD, playerA, "Noble Hierarch");
        addCard(HAND, playerA, "Lightning Helix");
        setLife(playerB, 3);
        attack(1, playerA, "Grizzly Bears");
        runCode("pending lethal damage", 1, DECLARE_ATTACKERS, playerA, (info, player, game) -> {
            // The isolated finish probe must work even if there is only
            // one node left in the ordinary priority search.
            MadTurnSearch.Result best = search(game, player.getId(), 1, 2);
            assertTrue(best.play instanceof PassAbility);
            assertEquals(GameStateEvaluator2.WIN_GAME_SCORE, best.value);
        });
        setStopAt(1, DECLARE_BLOCKERS);
        execute();
    }

    @Test
    public void resolveNewObligationBeforeScoringSearch() {
        addCard(HAND, playerB, "Summoner's Pact");
        addCard(LIBRARY, playerB, "Grizzly Bears");
        runCode("opponent turn", 1, BEGIN_COMBAT, playerB, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, playerB.getId(), 128, 0);
            assertTrue(best.play instanceof PassAbility);
            assertTrue(best.alternatives.stream().anyMatch(r -> r.value == GameStateEvaluator2.LOSE_GAME_SCORE));
        });
        setStopAt(1, POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void stillDevelopAfterCombat() {
        addCard(BATTLEFIELD, playerA, "Forest", 2);
        addCard(HAND, playerA, "Grizzly Bears");
        runCode("keep permanent progress", 1, POSTCOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 128, MadTurnSearch.RESOLUTION_ONLY);
            assertFalse(best.play instanceof PassAbility);
        });
        setStopAt(1, END_TURN);
        execute();
    }

    @Test
    public void doNotSpendTwoCardsForAnExpiredBenefit() {
        addCard(BATTLEFIELD, playerA, "Island", 4);
        addCard(BATTLEFIELD, playerA, "Blighted Agent");
        addCard(HAND, playerA, "Blazing Shoal", 2);
        runCode("short search", 1, POSTCOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 128, MadTurnSearch.RESOLUTION_ONLY);
            assertTrue(best.play instanceof PassAbility);
            assertEquals(2, player.getHand().size());
        });
        setStopAt(1, END_TURN);
        execute();
    }
}
