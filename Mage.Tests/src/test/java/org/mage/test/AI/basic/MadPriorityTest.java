package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.abilities.Ability;
import mage.abilities.SpellAbility;
import mage.game.Game;
import mage.player.ai.SimulatedPlayer2;
import org.junit.Assert;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

public class MadPriorityTest extends CardTestPlayerBaseWithAIHelps {
    @Test
    public void respondToLethalUpkeepTrigger() {
        setLife(playerA, 2);
        setLife(playerB, 3);
        addCard(Zone.BATTLEFIELD, playerB, "Sulfuric Vortex");
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        playerA.setAIPlayer(true);
        setStopAt(1, PhaseStep.PRECOMBAT_MAIN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void useDrawStepPriority() {
        setLife(playerA, 3);
        addCard(Zone.BATTLEFIELD, playerB, "Mountain");
        addCard(Zone.HAND, playerB, "Lightning Bolt");
        aiPlayStep(2, PhaseStep.DRAW, playerB);
        setStopAt(2, PhaseStep.PRECOMBAT_MAIN);
        execute();
        assertWonTheGame(playerB);
    }

    @Test
    public void attackBeforeSacrificingTheGoblinInSecondMain() {
        setLife(playerB, 6);
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.BATTLEFIELD, playerA, "Raging Goblin");
        addCard(Zone.HAND, playerA, "Goblin Grenade");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.POSTCOMBAT_MAIN, playerA);
        checkAttackers("deal the sixth point first", 1, playerA, "Raging Goblin");
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
        assertGraveyardCount(playerA, "Raging Goblin", 1);
    }

    @Test
    public void attackIntoLargerBlockerWithTrickOnlyLegalAfterBlocks() {
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon");
        addCard(Zone.BATTLEFIELD, playerA, "Plains");
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Ride Down");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, PhaseStep.DECLARE_BLOCKERS, playerA);
        block(1, playerB, "Ancient Brontodon", "Balduvian Bears");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertWonTheGame(playerA);
        assertGraveyardCount(playerA, "Ride Down", 1);
        assertPermanentCount(playerA, "Balduvian Bears", 1);
    }

    @Test
    public void anticipateOpposingActivationAfterAttackersTap() {
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerB, "Royal Assassin");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        checkAttackers("assassin would destroy the tapped flier", 1, playerA, "");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 20);
        assertPermanentCount(playerA, "Wind Drake", 1);
    }

    @Test
    public void counterOpposingLethalOnTheStack() {
        setLife(playerB, 3);
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        addCard(Zone.BATTLEFIELD, playerB, "Island", 2);
        addCard(Zone.HAND, playerB, "Counterspell");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Lightning Bolt", playerB);
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertLife(playerB, 3);
        assertGraveyardCount(playerB, "Counterspell", 1);
        assertGraveyardCount(playerA, "Lightning Bolt", 1);
    }

    @Test
    public void copyOurOwnLethalSequenceDuringEndStep() {
        setLife(playerB, 6);
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 3);
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        addCard(Zone.HAND, playerA, "Reverberate");
        castSpell(1, PhaseStep.END_TURN, playerA, "Lightning Bolt", playerB);
        aiPlayStep(1, PhaseStep.END_TURN, playerA);
        setStopAt(2, PhaseStep.UPKEEP);
        execute();
        assertWonTheGame(playerA);
        assertGraveyardCount(playerA, "Reverberate", 1);
    }

    @Test
    public void keepFriendlyFireOptionsButHideOpposingHand() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.BATTLEFIELD, playerA, "Boros Reckoner");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        runCode("compare public and private options", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            for (boolean ownHand : new boolean[]{false, true}) {
                Game sim = game.createSimulationForAI();
                SimulatedPlayer2 actor = new SimulatedPlayer2(sim.getPlayer(player.getId()), ownHand);
                sim.getState().getPlayers().put(actor.getId(), actor);
                boolean targetsReckoner = false;
                for (Ability play : actor.simulatePriority(sim)) {
                    if (play instanceof SpellAbility) {
                        Assert.assertTrue("opponent cannot see the Bolt", ownHand);
                        if (sim.getPermanent(play.getFirstTarget()) != null) {
                            targetsReckoner = true;
                        }
                    }
                }
                Assert.assertEquals("Reckoner can redirect the damage", ownHand, targetsReckoner);
            }
        });
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
    }
}
