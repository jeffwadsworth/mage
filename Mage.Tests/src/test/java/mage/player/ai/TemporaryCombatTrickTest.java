package mage.player.ai;

import mage.abilities.common.PassAbility;
import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.game.Game;
import org.mage.test.player.TestPlayer;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import java.util.HashMap;

import static org.junit.Assert.*;

public class TemporaryCombatTrickTest extends CardTestPlayerBaseWithAIHelps {
    private void check(String creature, PhaseStep step, boolean hold) {
        check("Disfigure", creature, step, hold, playerA);
    }

    private void check(String spell, String creature, PhaseStep step, boolean hold, TestPlayer caster) {
        addCard(Zone.BATTLEFIELD, caster, "Swamp", 3);
        addCard(Zone.HAND, caster, spell);
        addCard(Zone.BATTLEFIELD, caster == playerA ? playerB : playerA, creature);
        runCode("check both searches", 1, step, caster, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            SimulatedPlayerMCTS ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            PriorityNextAction action = (PriorityNextAction) PriorityNextAction.choices(ai, sim).stream()
                    .filter(m -> !m.isPass() && m.describe(sim).contains(creature)).findFirst().get();
            assertEquals(hold, action.shouldHold(sim));
            assertTrue(sim.getStack().isEmpty());
            assertEquals(1, ai.getHand().size());
            if (hold && step != PhaseStep.DECLARE_BLOCKERS) {
                MCTSNodeNextAction chosen = new MCTSExecutor(player.getId(), 1)
                        .search(game, MCTSPlayer.NextAction.PRIORITY);
                assertTrue(chosen.isPass());
                MadTurnSearch mad = new MadTurnSearch(player.getId(), 128,
                        System.nanoTime() + 1000000000L, false, new HashMap<>());
                mad.search(game.createSimulationForAI(), null, 1);
                assertTrue(mad.best() == null || mad.best().play instanceof PassAbility);
            }
        });
        setStopAt(2, PhaseStep.UPKEEP);
        execute();
        assertHandCount(caster, spell, 1);
    }

    @Test
    public void holdAgainstSurvivingCreature() {
        check("Hurloon Minotaur", PhaseStep.POSTCOMBAT_MAIN, true);
    }

    @Test
    public void waitUntilCombatIsRelevant() {
        check("Hurloon Minotaur", PhaseStep.PRECOMBAT_MAIN, true);
    }

    @Test
    public void preserveDamageReductionOnAttacker() {
        attack(1, playerA, "Hurloon Minotaur");
        check("Disfigure", "Hurloon Minotaur", PhaseStep.DECLARE_BLOCKERS, false, playerB);
    }

    @Test
    public void holdAfterCombatDamage() {
        attack(1, playerA, "Hurloon Minotaur");
        check("Disfigure", "Hurloon Minotaur", PhaseStep.COMBAT_DAMAGE, true, playerB);
    }

    @Test
    public void keepSpellThatAlsoDraws() {
        check("Afflict", "Hurloon Minotaur", PhaseStep.END_TURN, false, playerA);
    }

    @Test
    public void keepMarkedDamageKill() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Shock");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Shock", "Hurloon Minotaur");
        check("Hurloon Minotaur", PhaseStep.END_TURN, false);
    }

    @Test
    public void markedDamageDoesNotDestroyIndestructible() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Shock");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Shock", "Darksteel Sentinel");
        check("Darksteel Sentinel", PhaseStep.END_TURN, true);
    }

    @Test
    public void zeroToughnessBypassesIndestructible() {
        check("Darksteel Myr", PhaseStep.END_TURN, false);
    }

    @Test
    public void keepSpellWithCastTrigger() {
        addCard(Zone.BATTLEFIELD, playerA, "Firebrand Archer");
        check("Hurloon Minotaur", PhaseStep.END_TURN, false);
    }

    @Test
    public void combatElsewhereDoesNotJustifyAShrink() {
        addCard(Zone.BATTLEFIELD, playerA, "Centaur Courser");
        attack(1, playerA, "Centaur Courser");
        check("Disfigure", "Hurloon Minotaur", PhaseStep.DECLARE_BLOCKERS, true, playerB);
    }

    @Test
    public void holdNonlethalShrinkFromAnotherSpell() {
        check("Darkblast", "Hurloon Minotaur", PhaseStep.END_TURN, true, playerA);
    }

    @Test
    public void keepLethalShrink() {
        check("Grizzly Bears", PhaseStep.END_TURN, false);
    }
}
