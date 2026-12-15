package mage.player.ai;

import mage.abilities.common.PassAbility;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.*;

public class MCTSNodeTest {
    @Test
    public void defensiveReplyMustJustifyRiskingAnAttacker() {
        assertTrue(CombatProbe.reject(true, 0.14, 0.19));
        assertTrue(CombatProbe.reject(true, 0.19, 0.19));
        assertFalse(CombatProbe.reject(false, 0.14, 0.19));
        assertFalse(CombatProbe.reject(true, 0.25, 0.19));
        assertFalse(CombatProbe.reject(true, 1, 1));
    }

    @Test
    public void drawsAndForcedMovesReachTheRoot() {
        MCTSNode root = new MCTSNode(null);
        MCTSNode leaf = root.child("forced").child("pass");
        leaf.backpropagate(0.5);
        leaf.backpropagate(0);
        assertEquals(2, root.visits());
        assertEquals(0.25, root.mean(), 0.00001);
        assertEquals(root.mean(), leaf.mean(), 0.00001);
    }

    @Test
    public void selectionUsesFractionalRewardsAndOpponentPerspective() {
        MCTSNode root = new MCTSNode(null);
        MCTSNode a = root.child("a");
        MCTSNode b = root.child("b");
        for (double value : new double[]{1, 1, 0}) {
            a.backpropagate(value);
            b.backpropagate(1 - value);
        }
        assertTrue(a.uct(true) > b.uct(true));
        assertTrue(a.uct(false) < b.uct(false));
        assertTrue(root.child("unvisited").uct(true) > a.uct(true));
    }

    @Test
    public void finalChoiceUsesCompletedVisitsAndOnlyCurrentLegalMoves() {
        MCTSNode root = new MCTSNode(null);
        UUID actor = UUID.randomUUID();
        MCTSNodeNextAction pass = new PriorityNextAction(actor, new PassAbility());
        assertNull(root.best(Collections.singletonList(pass)));
        root.child(pass.key).backpropagate(0.5);
        root.child("unavailable").backpropagate(1);
        root.child("unavailable").backpropagate(1);
        assertSame(pass, root.best(Collections.singletonList(pass)));
        assertNull(root.best(Collections.emptyList()));
    }

    @Test
    public void capacitiesIncludeHoldingBackAndDoubleBlocks() {
        Map<UUID, List<UUID>> options = new LinkedHashMap<>();
        options.put(UUID.randomUUID(), Arrays.asList(UUID.randomUUID(), UUID.randomUUID()));
        assertEquals(3, MCTSNextActionFactory.assignments(options, id -> 1).size());
        assertEquals(4, MCTSNextActionFactory.assignments(options, id -> 2).size());
        assertEquals(1, MCTSNextActionFactory.assignments(options, id -> 0).size());
    }

    @Test
    public void wideCombatHasBoundedBranchingAndBothExtremes() {
        Map<UUID, List<UUID>> options = new LinkedHashMap<>();
        UUID defender = UUID.randomUUID();
        for (int i = 0; i < 100; i++) {
            options.put(UUID.randomUUID(), Collections.singletonList(defender));
        }
        List<Map<UUID, List<UUID>>> plans = MCTSNextActionFactory.assignments(options, id -> 1);
        assertTrue(plans.size() <= MCTSNextActionFactory.MAX_ACTIONS);
        assertTrue(plans.stream().anyMatch(Map::isEmpty));
        assertTrue(plans.stream().anyMatch(plan -> plan.size() == 100));
    }
}
