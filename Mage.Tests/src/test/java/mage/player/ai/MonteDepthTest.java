package mage.player.ai;

import mage.abilities.LoyaltyAbility;
import mage.abilities.common.PassAbility;
import mage.abilities.effects.common.DrawCardSourceControllerEffect;
import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.game.Game;
import mage.game.permanent.Permanent;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class MonteDepthTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void incompleteSurveyStillRechecksPromisingMoves() {
        List<MCTSNodeNextAction> choices = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            choices.add(new PriorityNextAction(UUID.randomUUID(), new PassAbility()));
        }
        AdaptiveSearch search = new AdaptiveSearch(choices);
        search.record(choices.get(1), 0.1, 0.4, 1);
        search.record(choices.get(2), 0.6, 0.4, 1);
        search.record(choices.get(3), 0.8, 0.4, 1);
        search.finish(100, 1);
        assertEquals(Arrays.asList(choices.get(0), choices.get(3), choices.get(2)), search.round());
        for (int i = 0; i < 2; i++) {
            search.record(choices.get(2), 0.6, 0.4, 1);
            search.record(choices.get(3), 0.8, 0.4, 1);
            search.finish(100, 1);
        }
        assertEquals(1, search.confirmations().size());
        assertTrue(search.round().contains(choices.get(20)));
        assertFalse(search.settled());
    }

    @Test
    public void clockTracksComplexityAndCapsTheReserve() {
        assertEquals(0, MCTSExecutor.extraAllowance(2, 40, 4, 6000, 12000));
        assertEquals(0, MCTSExecutor.extraAllowance(3, 3, 0, 6000, 12000));
        assertEquals(2000, MCTSExecutor.extraAllowance(5, 3, 0, 6000, 12000));
        assertEquals(6000, MCTSExecutor.extraAllowance(10, 20, 0, 6000, 12000));
        assertEquals(375, MCTSExecutor.extraAllowance(21, 3, 0, 6000, 375));
        assertEquals(0, MCTSExecutor.extraAllowance(21, 3, 0, 6000, 0));
    }

    @Test
    public void losingLoyaltyRequiresOrdinaryEvidence() {
        assertFalse(MaterialReview.noExpenditure(new LoyaltyAbility(new DrawCardSourceControllerEffect(1), -2)));
        assertTrue(MaterialReview.noExpenditure(new LoyaltyAbility(new DrawCardSourceControllerEffect(1), 1)));
    }

    @Test
    public void useFreeMaterial() {
        addCard(Zone.BATTLEFIELD, playerA, "Garruk, Primal Hunter");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertPermanentCount(playerA, "Beast Token", 1);
    }

    @Test
    public void directDamageUsesActualResolutionAndSameTarget() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 4);
        addCard(Zone.HAND, playerA, "Blaze");
        runCode("spend idle mana", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            MCTSPlayer ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            VariablePlays plays = new VariablePlays();
            int checked = 0;
            for (MCTSNodeNextAction action : PriorityNextAction.choices(ai, sim)) {
                PriorityNextAction move = (PriorityNextAction) action;
                if (move.isPass() || !AiAnalysis.targets(move.ability()).contains(playerB.getId())) {
                    continue;
                }
                Game branch = sim.createSimulationForAI();
                assertTrue(move.apply(branch.getPlayer(ai.getId()), branch));
                branch.getStack().resolve(branch);
                plays.observe(move, sim, branch, null, ai.getId());
                assertEquals(VariablePlays.order(move) > -3, plays.dominated(move));
                checked++;
            }
            assertTrue(checked >= 3);
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    private void pump(boolean followUp) {
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Kessig Wolf Run");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        if (followUp) {
            addCard(Zone.HAND, playerA, "Grizzly Bears");
        }
        runCode("compare mana variants", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            MCTSPlayer ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            VariablePlays plays = new VariablePlays();
            PriorityNextAction lowest = null, highest = null;
            for (MCTSNodeNextAction action : PriorityNextAction.choices(ai, sim)) {
                PriorityNextAction move = (PriorityNextAction) action;
                if (move.isPass() || move.ability().getManaCostsToPay().getVariableCosts().isEmpty()) {
                    continue;
                }
                Game branch = sim.createSimulationForAI();
                assertTrue("Reserved source counted twice", VariablePlays.order(move) >= -2);
                assertTrue(move.describe(sim), move.apply(branch.getPlayer(ai.getId()), branch));
                branch.getStack().resolve(branch);
                branch.applyEffects();
                Permanent creature = branch.getPermanent(AiAnalysis.targets(move.ability()).iterator().next());
                plays.observe(move, sim, branch, creature, ai.getId());
                if (VariablePlays.order(move) == 0) {
                    lowest = move;
                }
                if (VariablePlays.order(move) == -2) {
                    highest = move;
                }
            }
            assertNotNull(lowest);
            assertNotNull(highest);
            assertFalse(plays.dominated(highest));
            assertEquals(!followUp, plays.dominated(lowest));
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void preferBiggerEffectWithIdleMana() {
        pump(false);
    }

    @Test
    public void preserveCheaperVariantForAnotherSpell() {
        pump(true);
    }
}
