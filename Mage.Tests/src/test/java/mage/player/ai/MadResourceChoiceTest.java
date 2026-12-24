package mage.player.ai;

import mage.abilities.common.PassAbility;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.*;

public class MadResourceChoiceTest extends CardTestPlayerBaseWithAIHelps {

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
    public void preferSelectionOverUnusedMana() {
        checkSelection("Ponder");
    }

    @Test
    public void valueFilteringBeforeReplacementDraw() {
        checkSelection("Preordain");
    }

    private void checkSelection(String name) {
        addCard(BATTLEFIELD, playerA, "Island");
        addCard(HAND, playerA, name);
        addCard(LIBRARY, playerA, "Forest", 8);
        runCode("replenish hand", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 128, 0);
            assertFalse(best.play instanceof PassAbility);
            assertEquals(1, player.getHand().size());
        });
        setStopAt(1, BEGIN_COMBAT);
        execute();
    }

    @Test
    public void shallowPreviewCannotSpendManaForTemporaryStatsAlone() {
        addCard(BATTLEFIELD, playerA, "Island");
        addCard(BATTLEFIELD, playerA, "Inkmoth Nexus");
        runCode("preview", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 64, MadTurnSearch.RESOLUTION_ONLY);
            assertTrue(best.play instanceof PassAbility);
        });
        setStopAt(1, BEGIN_COMBAT);
        execute();
    }

    @Test
    public void keepActivationLeadingToWinningAttack() {
        addCard(BATTLEFIELD, playerA, "Island");
        addCard(BATTLEFIELD, playerA, "Mishra's Factory");
        setLife(playerB, 2);
        runCode("actual attack", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 256, 1);
            assertFalse(best.play instanceof PassAbility);
        });
        setStopAt(1, BEGIN_COMBAT);
        execute();
    }

    @Test
    public void rejectSelectionThatLosesAfterAnInterveningTurn() {
        addCard(BATTLEFIELD, playerA, "Island");
        addCard(HAND, playerA, "Summoner's Pact");
        addCard(HAND, playerA, "Ponder");
        addCard(LIBRARY, playerA, "Grizzly Bears", 8);
        runCode("next own upkeep", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, player.getId(), 256, 0);
            assertFalse(best.play instanceof PassAbility);
            assertEquals("Ponder", game.getCard(best.play.getSourceId()).getName());
            assertTrue(best.alternatives.stream().anyMatch(r -> r.value ==
                    mage.player.ai.score.GameStateEvaluator2.LOSE_GAME_SCORE));
        });
        setStopAt(1, BEGIN_COMBAT);
        execute();
    }

    @Test
    public void activationMustNotHideOpponentsReply() {
        addCard(BATTLEFIELD, playerA, "Misty Rainforest");
        addCard(LIBRARY, playerA, "Dryad Arbor", 3);
        addCard(BATTLEFIELD, playerA, "Island", 2);
        addCard(BATTLEFIELD, playerB, "Island", 3);
        addCard(BATTLEFIELD, playerB, "Blighted Agent");
        addCard(BATTLEFIELD, playerB, "Inkmoth Nexus");
        runCode("same reply window", 1, PRECOMBAT_MAIN, playerB, (info, player, game) -> {
            MadTurnSearch.Result best = search(game, playerB.getId(), 768, 1);
            assertTrue(best.play instanceof PassAbility);
        });
        setStopAt(1, BEGIN_COMBAT);
        execute();
    }
}
