package mage.player.ai;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.game.Game;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class MadContinuationTest extends CardTestPlayerBaseWithAIHelps {
    private MadTurnSearch search(Game game, UUID actor, Map<String, Integer> history) {
        MadTurnSearch worker = new MadTurnSearch(actor, 768, Long.MAX_VALUE, false, new LinkedHashMap<>());
        worker.loadScores(history);
        worker.search(game.createSimulationForAI(), null, 1);
        return worker;
    }

    @Test
    public void validateCachedScoreAndRejectChangedPosition() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        runCode("reuse and retry", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            UUID actor = player.getId();
            Map<String, Integer> history = new LinkedHashMap<>();
            MadTurnSearch cold = search(game, actor, history);
            cold.saveScores(history);
            assertFalse(history.isEmpty());
            for (int offset : new int[]{0, 10000, -10000}) {
                Map<String, Integer> guesses = new LinkedHashMap<>();
                history.forEach((key, value) -> guesses.put(key, value + offset));
                MadTurnSearch warm = search(game, actor, guesses);
                assertTrue("Identical decision must reuse the previous score", warm.scoreHits() > 0);
                assertEquals(cold.best().value, warm.best().value);
                assertEquals(cold.best().key(), warm.best().key());
            }
            Game changed = game.createSimulationForAI();
            changed.getPlayer(playerB.getId()).setLife(3, changed, null);
            MadTurnSearch lethal = search(changed, actor, history);
            assertEquals(0, lethal.scoreHits());
            assertEquals(playerB.getId(), lethal.best().play.getFirstTarget());
        });
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
    }
}
