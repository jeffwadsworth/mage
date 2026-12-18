package mage.player.ai;

import mage.game.Game;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;

public class MonteResponseTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void holdRemovalWhenPublicReplyPreservesTarget() {
        removal(false);
        assertHandCount(playerA, "Doom Blade", 1);
        assertPermanentCount(playerB, "River Boa", 1);
    }

    @Test
    public void removeWhenReplyCannotBePaid() {
        removal(true);
        assertGraveyardCount(playerB, "River Boa", 1);
    }

    @Test
    public void keepOtherTargetsOfSameSpell() {
        addCard(BATTLEFIELD, playerA, "Mountain");
        addCard(HAND, playerA, "Lightning Bolt");
        addCard(BATTLEFIELD, playerB, "Swamp");
        addCard(BATTLEFIELD, playerB, "Drudge Skeletons");
        addCard(BATTLEFIELD, playerB, "Grizzly Bears");
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertPermanentCount(playerB, "Drudge Skeletons", 1);
        assertGraveyardCount(playerB, "Grizzly Bears", 1);
    }

    private void removal(boolean tapped) {
        addCard(BATTLEFIELD, playerA, "Swamp", 2);
        addCard(HAND, playerA, "Doom Blade");
        addCard(BATTLEFIELD, playerB, "Forest", 1, tapped);
        addCard(BATTLEFIELD, playerB, "River Boa");
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
    }

    @Test
    public void deployLastOptionWithUnusedResources() {
        setLife(playerB, 9);
        addCard(BATTLEFIELD, playerA, "Mountain", 4);
        addCard(HAND, playerA, "Ember Hauler");
        addCard(BATTLEFIELD, playerB, "Swamp", 4, true);
        addCard(BATTLEFIELD, playerB, "Swamp");
        addCard(BATTLEFIELD, playerB, "Will-o'-the-Wisp");
        addCard(HAND, playerB, "Consume Spirit");
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertPermanentCount(playerA, "Ember Hauler", 1);
    }

    @Test
    public void developWithSmallPositiveLead() {
        setLife(playerB, 8);
        addCard(BATTLEFIELD, playerA, "Swamp", 5);
        addCard(BATTLEFIELD, playerA, "Vampire Nighthawk", 2);
        addCard(BATTLEFIELD, playerB, "Wastes", 5);
        addCard(HAND, playerA, "Drudge Skeletons");
        addCard(HAND, playerA, "Swamp", 2);
        runCode("verify small edge after settlement", 1, POSTCOMBAT_MAIN, playerA, (info, player, game) -> {
            MCTSExecutor search = new MCTSExecutor(player.getId(), 3);
            Game sim = search.sample(game);
            List<MCTSNodeNextAction> moves = PriorityNextAction.choices((MCTSPlayer) sim.getPlayer(player.getId()), sim);
            MCTSNodeNextAction cast = moves.stream().filter(m -> m.describe(sim).contains("Drudge Skeletons"))
                    .findFirst().get();
            AdaptiveSearch.Evidence evidence = new AdaptiveSearch.Evidence();
            for (int i = 0; i < 9; i++) {
                evidence.compare(i == 0 ? 0.894 : 0.899, 0.894);
            }
            assertFalse(evidence.supportsSpending());
            assertFalse(search.confirmedDeployment(cast, evidence));
            search.reviewPriority(sim, moves, System.nanoTime(), TimeUnit.SECONDS.toNanos(3));
            assertTrue(search.confirmedDeployment(cast, evidence));
            evidence.add(-0.03);
            assertFalse(search.confirmedDeployment(cast, evidence));
        });
        aiPlayStep(1, POSTCOMBAT_MAIN, playerA);
        setStopAt(1, END_TURN);
        execute();
        assertPermanentCount(playerA, "Drudge Skeletons", 1);
    }
}
