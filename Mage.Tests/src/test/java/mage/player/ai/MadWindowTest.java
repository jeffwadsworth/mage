package mage.player.ai;

import mage.abilities.common.PassAbility;
import mage.counters.CounterType;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.*;

public class MadWindowTest extends CardTestPlayerBaseWithAIHelps {

    @Test
    public void preserveWinningDeclarationBeforeGrowingTheTeam() {
        addCard(BATTLEFIELD, playerA, "Steel Overseer", 3);
        addCard(BATTLEFIELD, playerA, "Myr Retriever", 5);
        addCard(BATTLEFIELD, playerB, "Grizzly Bears", 5);
        addCounters(1, UPKEEP, playerA, "Steel Overseer", CounterType.P1P1, 12);
        setLife(playerB, 3);
        runCode("check first move", 1, PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MadTurnSearch search = new MadTurnSearch(player.getId(), 32,
                    System.nanoTime() + TimeUnit.SECONDS.toNanos(5), false, Collections.emptyMap());
            mage.game.Game sim = game.createSimulationForAI();
            sim.setGameOptions(game.getOptions().copy());
            search.search(sim, null, 0);
            assertNotNull(search.best());
            assertTrue(search.best().play instanceof PassAbility);
            assertEquals(mage.player.ai.score.GameStateEvaluator2.WIN_GAME_SCORE, search.best().value);
        });
        setStopAt(1, POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void doNotSpendAllSourcesOnAnUnavailableTemporaryAttacker() {
        addCard(BATTLEFIELD, playerA, "Forest", 4);
        addCard(BATTLEFIELD, playerA, "Destiny Spinner");
        addCard(BATTLEFIELD, playerA, "Enchantress's Presence", 2);
        aiPlayStep(1, PRECOMBAT_MAIN, playerA);
        setStopAt(1, BEGIN_COMBAT);
        execute();
        assertTappedCount("Forest", false, 4);
    }
}
