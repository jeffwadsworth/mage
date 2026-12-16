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
    public void smallLeadForDevelopmentDoesNotAuthorizeSpending() {
        AdaptiveSearch.Evidence e = new AdaptiveSearch.Evidence();
        e.add(0.03);
        e.add(-0.021);
        assertTrue(e.lead(false, true) > 0);
        assertTrue(e.lead(false, false) < 0);
        assertFalse(e.supportsSpending());
        e.add(-0.5);
        assertTrue(e.lead(false, true) < 0);
    }

    @Test
    public void confirmLeadersAndRevisitOtherOptions() {
        List<MCTSNodeNextAction> choices = new java.util.ArrayList<>();
        for (int i = 0; i < 7; i++) {
            choices.add(new PriorityNextAction(java.util.UUID.randomUUID(), new mage.abilities.common.PassAbility()));
        }
        AdaptiveSearch search = new AdaptiveSearch(choices);
        for (int i = 1; i < choices.size(); i++) {
            search.record(choices.get(i), 0.5 + 0.02 * i, 0.5, 1);
        }
        search.finish(100, 1);
        for (int i = 0; i < 2; i++) {
            List<MCTSNodeNextAction> focus = search.round();
            assertEquals(java.util.Arrays.asList(choices.get(0), choices.get(6), choices.get(5)), focus);
            search.record(choices.get(6), 0.62, 0.5, 1);
            search.record(choices.get(5), 0.60, 0.5, 1);
            search.finish(50, 1);
        }
        assertEquals(3, search.stats(choices.get(6)).count);
        assertEquals(7, search.round().size());
    }

    @Test
    public void nextLandMustSupplyTheMissingColor() {
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.HAND, playerA, "Mountain");
        runCode("future source", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            ManaDevelopment.Capacity pool = new ManaDevelopment.Capacity(game, player.getId(), false);
            mage.Mana cost = mage.Mana.GreenMana(1);
            cost.add(mage.Mana.RedMana(1));
            assertTrue(pool.unlocksNextTurn(game, game.getPlayer(player.getId()), java.util.Collections.singletonList(cost)));
            assertFalse(pool.unlocksNextTurn(game, game.getPlayer(player.getId()),
                    java.util.Collections.singletonList(mage.Mana.GreenMana(2))));
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void dualLandAndFutureUntap() {
        addCard(Zone.BATTLEFIELD, playerA, "Stomping Ground");
        addCard(Zone.BATTLEFIELD, playerA, "Island");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        runCode("independent sources", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            Permanent dual = find(sim, "Stomping Ground");
            dual.setTapped(false);
            ManaDevelopment plan = new ManaDevelopment(sim, sim.getPlayer(player.getId()));
            mage.Mana both = mage.Mana.RedMana(1);
            both.add(mage.Mana.GreenMana(1));
            ManaDevelopment.Capacity pool = new ManaDevelopment.Capacity(sim, player.getId(), false);
            assertEquals(1, pool.missing(java.util.Collections.singleton(both)));
            assertEquals(0, pool.missing(java.util.Collections.singleton(mage.Mana.GreenMana(1))));
            assertEquals(0, plan.responseCost(sim), 0.001);
            dual.setTapped(true);
            assertTrue(plan.responseCost(sim) > 0);
            assertEquals(0, plan.progress(sim), 0.001);
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void landEntryChoicesKeepSeparateEvidence() {
        addCard(Zone.HAND, playerA, "Stomping Ground");
        runCode("compare optional entry payment", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            MCTSPlayer ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            List<MCTSNodeNextAction> moves = PriorityNextAction.choices(ai, sim);
            ManaDevelopment.entryChoices(sim, player.getId(), moves, () -> false);
            java.util.Set<String> keys = new java.util.HashSet<>();
            java.util.Set<Integer> life = new java.util.HashSet<>();
            for (MCTSNodeNextAction move : moves) {
                if (!move.isPass()) {
                    Game branch = sim.createSimulationForAI();
                    assertTrue(move.apply(branch.getPlayer(player.getId()), branch));
                    keys.add(move.key);
                    life.add(branch.getPlayer(player.getId()).getLife());
                }
            }
            assertEquals(2, keys.size());
            assertEquals(2, life.size());
            assertEquals(1, ai.getHand().size());
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void playThirdSourceToUnlockColor() {
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.BATTLEFIELD, playerA, "Dragonskull Summit");
        addCard(Zone.HAND, playerA, "Stomping Ground");
        addCard(Zone.HAND, playerA, "Boggart Ram-Gang");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertPermanentCount(playerA, "Stomping Ground", 1);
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
