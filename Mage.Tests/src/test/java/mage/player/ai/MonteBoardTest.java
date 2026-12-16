package mage.player.ai;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.game.Game;
import mage.game.permanent.Permanent;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.List;

import static org.junit.Assert.*;

public class MonteBoardTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    private static Permanent find(Game game, String name) {
        return game.getBattlefield().getAllPermanents().stream()
                .filter(p -> name.equals(p.getName())).findFirst().get();
    }

    @Test
    public void teamRewardsScaleAndRepeatableDrawHasValue() {
        addCard(Zone.BATTLEFIELD, playerA, "Signal Pest");
        addCard(Zone.BATTLEFIELD, playerA, "Jayemdae Tome");
        addCard(Zone.BATTLEFIELD, playerA, "Vault Skirge");
        runCode("roles", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Permanent pest = find(game, "Signal Pest");
            assertEquals(0, MCTSExecutor.recurring(pest, game, 1), 0.001);
            assertTrue(MCTSExecutor.recurring(pest, game, 4) > MCTSExecutor.recurring(pest, game, 2));
            assertTrue(MCTSExecutor.recurring(find(game, "Jayemdae Tome"), game, 2) > 0);
            assertTrue(MCTSExecutor.recurring(find(game, "Vault Skirge"), game, 2) > 0);
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void exhaustedSearchRetainsLegalPass() {
        addCard(Zone.HAND, playerA, "Forest");
        addCard(Zone.HAND, playerA, "Island");
        runCode("deadline", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            StrategicPlan plan = new StrategicPlan(2, 4, 5, 3, true, true);
            MCTSExecutor executor = new MCTSExecutor(player.getId(), 1, plan, 1);
            assertTrue(executor.search(game, MCTSPlayer.NextAction.PRIORITY).isPass());
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void onlyLegalFlyingBlockerMatters() {
        addCard(Zone.BATTLEFIELD, playerA, "Ornithopter");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Air Elemental");
        runCode("coverage", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            find(sim, "Grizzly Bears").setTapped(true);
            assertEquals(0, MCTSExecutor.lostCoverage(game, sim, player.getId()), 0.001);
            find(sim, "Ornithopter").setTapped(true);
            assertTrue(MCTSExecutor.lostCoverage(game, sim, player.getId()) > 0);
            assertFalse(find(game, "Ornithopter").isTapped());
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void attachmentAndIndependentTargetSamples() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 4);
        addCard(Zone.BATTLEFIELD, playerA, "Cranial Plating");
        addCard(Zone.BATTLEFIELD, playerA, "Ornithopter");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        runCode("attach", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            MCTSPlayer ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            Permanent equipment = find(sim, "Cranial Plating");
            Permanent target = find(sim, "Ornithopter");
            List<MCTSNodeNextAction> moves = PriorityNextAction.choices(ai, sim);
            AdaptiveSearch search = new AdaptiveSearch(moves);
            search.prioritizeTargets();
            int same = 0, different = 0;
            for (MCTSNodeNextAction move : moves) {
                PriorityNextAction choice = (PriorityNextAction) move;
                if (!equipment.getId().equals(choice.ability().getSourceId())) {
                    continue;
                }
                if (equipment.getAttachedTo() == null) {
                    assertFalse(PriorityNextAction.redundantActivation(choice.ability(), sim));
                    equipment.attachTo(target.getId(), choice.ability(), sim);
                }
                if (AiAnalysis.targets(choice.ability()).contains(target.getId())) {
                    assertTrue(PriorityNextAction.redundantActivation(choice.ability(), sim));
                    same++;
                } else {
                    assertFalse(PriorityNextAction.redundantActivation(choice.ability(), sim));
                    different++;
                }
                search.record(move, 0.7, 0.5, 1);
                search.record(move, 0.7, 0.5, 1);
                assertTrue(search.needsConfirmation(move));
                search.record(move, 0.7, 0.5, 1);
                assertFalse(search.needsConfirmation(move));
            }
            assertEquals(2, same);
            assertEquals(2, different);
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }
}
