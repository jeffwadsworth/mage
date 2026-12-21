package mage.player.ai;

import mage.abilities.common.PassAbility;
import mage.constants.PhaseStep;
import mage.constants.RangeOfInfluence;
import mage.constants.Zone;
import mage.game.Game;
import mage.players.PlayerType;
import mage.util.ThreadUtils;
import mage.util.XmageThreadFactory;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class FullPlayoutTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void copiedSeatRetainsItsOwnPlayerType() {
        ComputerPlayerFullMC player = new ComputerPlayerFullMC("Full", RangeOfInfluence.ALL, 1);
        assertEquals(ComputerPlayerFullMC.class, player.copy().getClass());
        assertEquals(player.getId(), player.copy().getId());
        assertTrue(PlayerType.getByDescription("Computer - full playout MC").isWorkablePlayer());
        assertEquals(PlayerType.COMPUTER_MONTE_CARLO, PlayerType.getByDescription("Computer - monte carlo"));
    }

    @Test
    public void pendingVisitsSpreadAcrossMovesAndOnlyCompletedResultsCount() {
        FullPlayout.Root root = new FullPlayout.Root(Arrays.asList(
                new PriorityNextAction(UUID.randomUUID(), new PassAbility()),
                new PriorityNextAction(UUID.randomUUID(), new PassAbility())));
        FullPlayout.Stats a = root.reserve();
        FullPlayout.Stats b = root.reserve();
        assertNotSame(a, b);
        root.commit(a, Double.NaN);
        assertEquals(0, a.games());
        assertEquals(0, a.draws);
        root.commit(b, 0);
        assertTrue(a.estimate() > b.estimate());
        root.close();
        root.commit(a, 1);
        assertEquals(0, a.games());
        assertNull(root.reserve());
    }

    @Test
    public void outcomesStayDistinctAndAnEarlyLossDoesNotEarnExtraCredit() {
        FullPlayout.Stats row = new FullPlayout.Stats("action");
        row.record(1);
        row.record(0.5);
        row.record(0);
        row.record(Double.NaN);
        assertEquals(3, row.games());
        assertEquals(1, row.wins);
        assertEquals(1, row.losses);
        assertEquals(1, row.draws);
        assertEquals(0.5, row.mean(), 0);
        row.record(0);
        assertTrue(row.estimate() < 0.5);
    }

    @Test
    public void parallelGamesReachOppositeResultsBeyondThreeTurnsWithoutChangingLiveGame() {
        runCode("independent full games", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            UUID actor = player.getId();
            UUID rival = playerB.getId();
            int originalSize = game.getPlayer(actor).getLibrary().size();
            Game win = game.createSimulationForAI();
            Game loss = game.createSimulationForAI();
            // Only basic lands. The player with two draws left runs out on turn six or seven.
            trim(win, rival);
            trim(loss, actor);
            CyclicBarrier ready = new CyclicBarrier(2);
            ExecutorService pool = Executors.newFixedThreadPool(2,
                    new XmageThreadFactory(ThreadUtils.THREAD_PREFIX_AI_SIMULATION_MCTS));
            try {
                Future<Double> first = pool.submit(() -> play(ready, actor, win));
                Future<Double> second = pool.submit(() -> play(ready, actor, loss));
                assertEquals(1.0, first.get(20, TimeUnit.SECONDS), 0);
                assertEquals(0.0, second.get(20, TimeUnit.SECONDS), 0);
            } catch (Exception e) {
                throw new AssertionError(e);
            } finally {
                pool.shutdownNow();
            }
            assertEquals(1, game.getTurnNum());
            assertEquals(originalSize, game.getPlayer(actor).getLibrary().size());
            assertEquals(2, win.getPlayer(rival).getLibrary().size());
            assertEquals(2, loss.getPlayer(actor).getLibrary().size());
            assertFalse(game.checkIfGameIsOver());
            FullPlayout.Tree expired = new FullPlayout.Tree(actor, System.nanoTime() - 1);
            assertTrue(Double.isNaN(expired.play(win, new PriorityNextAction(actor, new PassAbility()))));
        });
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
    }

    @Test
    public void searchChoosesTerminalWinOverLosingOnTheNextDraw() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Lava Spike");
        runCode("terminal choice", 1, PhaseStep.POSTCOMBAT_MAIN, playerA, (info, player, game) -> {
            UUID actor = player.getId();
            Game snapshot = game.createSimulationForAI();
            snapshot.getPlayer(actor).getLibrary().clear();
            snapshot.getPlayer(actor).setLife(3, snapshot, null);
            snapshot.getPlayer(playerB.getId()).setLife(3, snapshot, null);
            MCTSNodeNextAction move = FullPlayout.search(snapshot, actor, MCTSPlayer.NextAction.PRIORITY, 1);
            assertTrue(move instanceof PriorityNextAction);
            assertEquals(playerB.getId(), ((PriorityNextAction) move).ability().getFirstTarget());
            assertEquals(3, snapshot.getPlayer(playerB.getId()).getLife());
            assertTrue(snapshot.getStack().isEmpty());
        });
        setStopAt(1, PhaseStep.END_TURN);
        execute();
    }

    private static void trim(Game game, UUID id) {
        while (game.getPlayer(id).getLibrary().size() > 2) {
            game.getPlayer(id).getLibrary().removeFromTop(game);
        }
        assertEquals(2, game.getPlayer(id).getLibrary().size());
    }

    private static double play(CyclicBarrier ready, UUID actor, Game game) throws Exception {
        ThreadUtils.ensureRunInGameThread();
        ready.await(10, TimeUnit.SECONDS);
        FullPlayout.Tree tree = new FullPlayout.Tree(actor, System.nanoTime() + TimeUnit.SECONDS.toNanos(15));
        return tree.play(game, new PriorityNextAction(actor, new PassAbility()));
    }
}
