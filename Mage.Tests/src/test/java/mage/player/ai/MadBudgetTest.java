package mage.player.ai;

import mage.constants.PhaseStep;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class MadBudgetTest {
    @Test
    public void reserveTimeForResponsesAndCombat() {
        ComputerPlayer6.TurnBudget budget = new ComputerPlayer6.TurnBudget(UUID.randomUUID(), 1, 4);
        long quiet = budget.allocate(PhaseStep.UPKEEP, false, false);
        long stack = budget.allocate(PhaseStep.UPKEEP, false, true);
        long combat = budget.allocate(PhaseStep.DECLARE_ATTACKERS, true, false);
        assertTrue(quiet > 0 && quiet < stack && stack < combat);
        budget.spend(TimeUnit.MILLISECONDS.toNanos(3980));
        assertEquals(TimeUnit.MILLISECONDS.toNanos(20), budget.allocate(PhaseStep.END_TURN, false, true));
        budget.spend(TimeUnit.SECONDS.toNanos(1));
        assertEquals(0, budget.allocate(PhaseStep.END_TURN, false, true));
    }

    @Test
    public void isolateWorkersAndBoundTurnHistory() {
        Map<String, String> previous = new LinkedHashMap<>();
        for (int i = 0; i < 150; i++) {
            previous.put("position" + i, "move" + i);
        }
        MadTurnSearch worker = new MadTurnSearch(UUID.randomUUID(), 768, Long.MAX_VALUE, false, previous);
        previous.clear();
        worker.saveHints(previous);
        assertEquals(128, previous.size());
        assertFalse(previous.containsKey("position0"));
        assertEquals("move149", previous.get("position149"));
        assertNull(worker.best());
    }

    @Test
    public void isolatePriorityScoresAndEvictOldestAcrossWindows() {
        UUID game = UUID.randomUUID();
        ComputerPlayer6.TurnBudget budget = new ComputerPlayer6.TurnBudget(game, 1, 4);
        MadTurnSearch worker = new MadTurnSearch(UUID.randomUUID(), 768, Long.MAX_VALUE, false, budget.hints);
        for (int i = 0; i < 140; i++) {
            budget.scores.put("state" + i, i);
        }
        worker.loadScores(budget.scores);
        worker.saveScores(budget.scores);
        assertEquals(128, budget.scores.size());
        assertFalse(budget.scores.containsKey("state11"));
        assertEquals(Integer.valueOf(139), budget.scores.get("state139"));
        assertTrue(new ComputerPlayer6.TurnBudget(game, 2, 4).scores.isEmpty());
        assertNull(worker.best());
    }
}
