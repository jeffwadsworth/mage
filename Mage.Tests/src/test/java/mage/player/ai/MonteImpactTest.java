package mage.player.ai;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.game.Game;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class MonteImpactTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    private List<String> review(Game live, UUID actor, String card) {
        MCTSExecutor executor = new MCTSExecutor(actor, 1);
        Game sim = executor.sample(live);
        List<MCTSNodeNextAction> moves = PriorityNextAction.choices((MCTSPlayer) sim.getPlayer(actor), sim);
        moves.removeIf(m -> !((PriorityNextAction) m).describe(sim).contains(card));
        List<String> before = descriptions(sim, moves);
        assertTrue(before.toString(), before.stream().anyMatch(s -> s.contains("X=0")));
        assertTrue(before.toString(), before.stream().anyMatch(s -> s.contains("X=1")));
        if (card.equals("Kessig Wolf Run")) {
            assertTrue(before.toString(), before.stream().anyMatch(s -> s.contains("Hill Giant")));
            assertTrue(before.toString(), before.stream().anyMatch(s -> s.contains("Grizzly Bears")));
        }
        executor.reviewPriority(sim, moves, System.nanoTime(), TimeUnit.SECONDS.toNanos(4));
        return descriptions(sim, moves);
    }

    private List<String> descriptions(Game sim, List<MCTSNodeNextAction> moves) {
        return moves.stream().map(m -> ((PriorityNextAction) m).describe(sim)).collect(Collectors.toList());
    }

    private void burn(boolean trigger) {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 3);
        addCard(Zone.HAND, playerA, "Bonfire of the Damned");
        if (trigger) {
            addCard(Zone.BATTLEFIELD, playerA, "Firebrand Archer");
        }
        runCode("compare damage", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            List<String> kept = review(game, player.getId(), "Bonfire");
            assertEquals(kept.toString(), trigger, kept.stream().anyMatch(s -> s.contains("X=0")));
            assertTrue(kept.toString(), kept.stream().anyMatch(s -> s.contains("X=1")));
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void noDamage() {
        burn(false);
    }

    @Test
    public void castTriggerDealsDamage() {
        burn(true);
    }

    private void pump(boolean attacking) {
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Kessig Wolf Run");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Hill Giant");
        if (attacking) {
            attack(1, playerA, "Grizzly Bears");
        }
        runCode("compare pump", 1, attacking ? PhaseStep.DECLARE_BLOCKERS : PhaseStep.PRECOMBAT_MAIN,
                playerA, (info, player, game) -> {
            List<String> kept = review(game, player.getId(), "Kessig Wolf Run");
            assertFalse(kept.toString(), kept.stream().anyMatch(s -> s.contains("Hill Giant") || s.contains("X=0")));
            assertEquals(kept.toString(), attacking, kept.stream().anyMatch(s -> s.contains("Grizzly Bears")));
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void deferBeforeCombat() {
        pump(false);
    }

    @Test
    public void boostOnlyAttackerAfterBlocks() {
        pump(true);
    }
}
