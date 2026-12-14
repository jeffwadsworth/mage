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

import java.util.ArrayList;
import java.util.List;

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

    @Test
    public void keepPumpWhenOpponentHasLethal() {
        List<String> actions = new ArrayList<>();
        addCustomCardWithAbility("stats", playerA, new PreventRepeatedActionsTest.CollectUsedAbilitiesStats(actions));
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Centaur Courser");
        addCard(Zone.BATTLEFIELD, playerB, "Forest");
        addCard(Zone.HAND, playerB, "Giant Growth");
        attack(1, playerA, "Centaur Courser");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
        Assert.assertTrue(actions.toString(), actions.isEmpty());
    }

    @Test
    public void savePumpWhenAttackIsAlreadyLethal() {
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Centaur Courser");
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.HAND, playerA, "Giant Growth");
        attack(1, playerA, "Centaur Courser");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
        assertHandCount(playerA, "Giant Growth", 1);
    }

    @Test
    public void regenerateInResponseToDestruction() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Murder");
        addCard(Zone.BATTLEFIELD, playerB, "Drudge Skeletons");
        addCard(Zone.BATTLEFIELD, playerB, "Swamp");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Murder", "Drudge Skeletons");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertPermanentCount(playerB, "Drudge Skeletons", 1);
        assertTapped("Drudge Skeletons", true);
    }

    @Test
    public void offerPumpOnlyOnFriendlyCreatures() {
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Centaur Courser");
        addCard(Zone.HAND, playerA, "Giant Growth");
        runCode("inspect pump options", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            SimulatedPlayer2 actor = new SimulatedPlayer2(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(actor.getId(), actor);
            boolean found = false;
            for (Ability play : actor.simulatePriority(sim)) {
                if (play instanceof SpellAbility) {
                    Assert.assertEquals("Balduvian Bears", sim.getPermanent(play.getFirstTarget()).getName());
                    found = true;
                }
            }
            Assert.assertTrue("Keep the useful option", found);
        });
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
    }

    @Test
    public void spendPumpWhenItMakesTheAttackLethal() {
        setLife(playerB, 5);
        addCard(Zone.BATTLEFIELD, playerA, "Centaur Courser");
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.HAND, playerA, "Giant Growth");
        attack(1, playerA, "Centaur Courser");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
        assertGraveyardCount(playerA, "Giant Growth", 1);
    }

    @Test
    public void holdGrowthBeforeCombatWhenNoCreatureNeedsSaving() {
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.BATTLEFIELD, playerA, "Leatherback Baloth");
        addCard(Zone.BATTLEFIELD, playerB, "Centaur Courser");
        addCard(Zone.HAND, playerA, "Giant Growth");
        aiPlayPriority(1, PhaseStep.UPKEEP, playerA);
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        attack(1, playerA, "Leatherback Baloth");
        block(1, playerB, "Centaur Courser", "Leatherback Baloth");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertHandCount(playerA, "Giant Growth", 1);
        assertTapped("Forest", false);
        assertGraveyardCount(playerB, "Centaur Courser", 1);
    }

    @Test
    public void keepShadeManaUntilTheBlockIsKnown() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.BATTLEFIELD, playerA, "Dread Shade");
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears");
        aiPlayPriority(1, PhaseStep.UPKEEP, playerA);
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        attack(1, playerA, "Dread Shade");
        block(1, playerB, "Balduvian Bears", "Dread Shade");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertTappedCount("Swamp", false, 3);
        assertGraveyardCount(playerB, "Balduvian Bears", 1);
    }

    @Test
    public void pumpInResponseToRemovalBeforeCombat() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        addCard(Zone.BATTLEFIELD, playerB, "Forest");
        addCard(Zone.HAND, playerB, "Giant Growth");
        addCard(Zone.BATTLEFIELD, playerB, "Runeclaw Bear");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Lightning Bolt", "Runeclaw Bear");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertGraveyardCount(playerB, "Giant Growth", 1);
        assertPermanentCount(playerB, "Runeclaw Bear", 1);
    }

    @Test
    public void replenishEmptyHandWithoutSpendingAllLife() {
        addCard(Zone.BATTLEFIELD, playerA, "Necropotence");
        addCard(Zone.LIBRARY, playerA, "Swamp", 6);
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(2, PhaseStep.UPKEEP);
        execute();
        Assert.assertTrue("Pay life only while the hand is depleted", playerA.getLife() >= 18 && playerA.getLife() < 20);
        assertHandCount(playerA, 20 - playerA.getLife());
    }

    @Test
    public void preserveLifeAtOneEvenWithEmptyHand() {
        setLife(playerA, 1);
        addCard(Zone.BATTLEFIELD, playerA, "Necropotence");
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(2, PhaseStep.UPKEEP);
        execute();
        assertLife(playerA, 1);
        assertHandCount(playerA, 0);
    }
}
