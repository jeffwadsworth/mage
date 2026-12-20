package mage.player.ai;

import mage.abilities.common.PassAbility;
import org.junit.Test;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.*;

public class AdaptiveSearchTest {
    @Test
    public void selectionTieMustBeSmallAndWithinPairedError() {
        AdaptiveSearch.Evidence e = new AdaptiveSearch.Evidence();
        e.add(-0.0025);
        assertFalse(e.inSelectionTie());
        for (int i = 1; i < 34; i++) {
            e.add(-0.0025);
        }
        assertTrue(e.inSelectionTie());
        for (int i = 0; i < 100; i++) {
            e.add(-0.0025);
        }
        assertFalse(e.inSelectionTie());
        AdaptiveSearch.Evidence uncertain = new AdaptiveSearch.Evidence();
        uncertain.add(0.02);
        uncertain.add(-0.05);
        uncertain.add(-0.015);
        assertTrue(uncertain.inSelectionTie());
        uncertain.add(-0.4);
        assertFalse(uncertain.inSelectionTie());
        AdaptiveSearch.Evidence smallGain = new AdaptiveSearch.Evidence();
        smallGain.add(0.01);
        smallGain.add(0.01);
        smallGain.add(0.01);
        assertTrue(smallGain.inSelectionTie());
        e.add(-0.75);
        assertFalse(e.inSelectionTie());
    }

    @Test
    public void requireRepeatedConsistentGains() {
        AdaptiveSearch.Evidence e = new AdaptiveSearch.Evidence();
        e.add(0.3);
        e.add(0.3);
        assertFalse(e.convincing());
        e.add(0.3);
        assertTrue(e.convincing());
        e.add(-0.9);
        assertFalse(e.convincing());
    }

    @Test
    public void increaseDepthOnlyWhenBudgetCanCoverAnotherComparison() {
        MCTSNodeNextAction pass = new PriorityNextAction(UUID.randomUUID(), new PassAbility());
        MCTSNodeNextAction play = new PriorityNextAction(UUID.randomUUID(), new PassAbility());
        AdaptiveSearch search = new AdaptiveSearch(Arrays.asList(pass, play));
        assertEquals(1, search.depth(3, 1000));
        search.record(play, 0.51, 0.50, 1);
        search.finish(100, 1);
        assertEquals(1, search.depth(3, 120));
        assertEquals(2, search.depth(3, 1000));
        search.record(play, 0.31, 0.30, 2);
        search.finish(200, 2);
        assertEquals(3, search.depth(3, 1000));
        assertEquals(1, search.depth(1, 1000));
        assertEquals(0.01, search.stats(play).mean, 1e-6);
        assertEquals(2, search.stats(play).count);

        AdaptiveSearch clear = new AdaptiveSearch(Arrays.asList(pass, play));
        for (int depth = 1; depth <= 2; depth++) {
            clear.record(play, 0.90, 0.30, depth);
            clear.finish(100, depth);
        }
        assertEquals(2, clear.depth(3, 1000));
    }

    @Test
    public void closeRunnersUpKeepSearching() {
        MCTSNodeNextAction pass = new PriorityNextAction(UUID.randomUUID(), new PassAbility());
        MCTSNodeNextAction play = new PriorityNextAction(UUID.randomUUID(), new PassAbility());
        AdaptiveSearch clear = new AdaptiveSearch(Arrays.asList(pass, play));
        AdaptiveSearch noisy = new AdaptiveSearch(Arrays.asList(pass, play));
        for (int i = 0; i < 3; i++) {
            clear.record(play, 0.8, 0.5, 1);
            noisy.record(play, i == 1 ? 0.1 : 0.9, 0.5, 1);
            clear.finish(10, 1);
            noisy.finish(10, 1);
            assertEquals(i == 2, clear.settled());
            assertFalse(noisy.settled());
        }
    }

    @Test
    public void rejectGainEqualToNoise() {
        AdaptiveSearch.Evidence e = new AdaptiveSearch.Evidence();
        e.add(0);
        e.add(0.4);
        assertFalse(e.supportsSpending());
        e.add(0.3);
        assertTrue(e.supportsSpending());
    }

    @Test
    public void stopRepeatedExactTies() {
        MCTSNodeNextAction pass = new PriorityNextAction(UUID.randomUUID(), new PassAbility());
        MCTSNodeNextAction play = new PriorityNextAction(UUID.randomUUID(), new PassAbility());
        AdaptiveSearch search = new AdaptiveSearch(Arrays.asList(pass, play));
        for (int i = 1; i <= 5; i++) {
            search.record(play, 0.5, 0.5, 1);
            search.finish(50, 1);
            assertEquals(i == 5, search.settled());
        }
    }
}
