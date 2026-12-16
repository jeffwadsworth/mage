package mage.server;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PairingsTest {
    private final TableManagerImpl.Pairings<Object> pairings = new TableManagerImpl.Pairings<>();
    private final UUID parent = UUID.randomUUID();
    private final UUID table = UUID.randomUUID();
    private final Object controller = new Object();
    private final Map<UUID, Object> live = new ConcurrentHashMap<>();

    PairingsTest() {
        live.put(parent, new Object());
        live.put(table, controller);
        pairings.register(parent, table, controller);
    }

    @Test
    void healthDuringSaveAndBetweenGamesPreservesBothSemifinals() throws Exception {
        UUID other = UUID.randomUUID();
        Object sibling = new Object();
        live.put(other, sibling);
        pairings.register(parent, other, sibling);
        TableController.MatchTransition transition = new TableController.MatchTransition();
        for (int game = 1; game <= 3; game++) {
            CountDownLatch saving = new CountDownLatch(1);
            CountDownLatch written = new CountDownLatch(1);
            FutureTask<Boolean> replay = new FutureTask<>(() -> transition.finish(() -> {
                saving.countDown();
                try {
                    return written.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    throw new AssertionError(ex);
                }
            }));
            new Thread(replay).start();
            try {
                assertTrue(saving.await(5, TimeUnit.SECONDS));
                assertTrue(pairings.owns(parent, table, controller));
                assertTrue(transition.isHealthy(() -> fail("Inspected players during replay save")));
                live.remove(table);
                pairings.repair(live, live::putIfAbsent);
                assertSame(controller, live.get(table));
            } finally {
                written.countDown();
            }
            assertTrue(replay.get(5, TimeUnit.SECONDS));
            assertFalse(transition.isHealthy(() -> false));
            assertTrue(pairings.owns(parent, table, controller));
        }
        pairings.remove(table);
        live.remove(table);
        pairings.repair(live, live::putIfAbsent);
        assertFalse(live.containsKey(table));
        assertTrue(pairings.owns(parent, other, sibling));
    }

    @Test
    void failedTransitionReleasesHealthCheck() {
        TableController.MatchTransition transition = new TableController.MatchTransition();
        assertThrows(IllegalStateException.class, () -> transition.finish(() -> {
            throw new IllegalStateException();
        }));
        assertFalse(java.util.concurrent.CompletableFuture.supplyAsync(
                () -> transition.isHealthy(() -> false)).join());
    }

    @Test
    void neverRestoresWithoutParentOrAfterCancellation() {
        Object tournament = live.remove(parent);
        live.remove(table);
        pairings.repair(live, live::put);
        assertFalse(live.containsKey(table));
        pairings.remove(parent);
        live.put(parent, tournament);
        pairings.repair(live, live::put);
        assertFalse(live.containsKey(table));
        assertFalse(pairings.owns(parent, table, controller));
    }

    @Test
    void replacementAndUnrelatedTablesStayIndependent() {
        Object replacement = new Object();
        live.put(table, replacement);
        pairings.repair(live, live::put);
        assertSame(replacement, live.get(table));
        assertFalse(pairings.owns(parent, table, replacement));
        assertFalse(pairings.owns(null, table, controller));
        assertFalse(pairings.owns(parent, UUID.randomUUID(), controller));
    }
}
