package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

public class MadTurnSearchTest extends CardTestPlayerBaseWithAIHelps {
    private void attackIntoReply(boolean extra, int life) {
        setLife(playerA, 19);
        setLife(playerB, life);
        addCard(Zone.BATTLEFIELD, playerB, "Liliana of the Veil");
        addCard(Zone.BATTLEFIELD, playerA, "Fire Elemental");
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.BATTLEFIELD, playerA, "Forest", extra ? 7 : 6);
        addCard(Zone.HAND, playerA, "Scorching Spear");
        addCard(Zone.HAND, playerA, "Grunn, the Lonely King");
        addCard(Zone.HAND, playerA, "Mountain");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Scorching Spear", "Liliana of the Veil");
        waitStackResolved(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Grunn, the Lonely King");
        if (extra) {
            // Keep the same set of attacking options in both positions.
            waitStackResolved(1, PhaseStep.PRECOMBAT_MAIN, playerA);
            addCard(Zone.HAND, playerA, "Scryb Sprites");
            castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Scryb Sprites");
        }
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void removeSourceOfCostlyNextMainReply() {
        attackIntoReply(false, 17);
        assertLife(playerB, 17);
        assertGraveyardCount(playerB, "Liliana of the Veil", 1);
    }

    @Test
    public void keepPressureWithCheapAlternative() {
        attackIntoReply(true, 17);
        assertLife(playerB, 12);
        assertCounterCount(playerB, "Liliana of the Veil", mage.counters.CounterType.LOYALTY, 2);
    }

    @Test
    public void surrenderCheapestBodyWhenReplyResolves() {
        addCard(Zone.BATTLEFIELD, playerB, "Liliana of the Veil");
        addCard(Zone.BATTLEFIELD, playerA, "Fire Elemental");
        addCard(Zone.BATTLEFIELD, playerA, "Grunn, the Lonely King");
        addCard(Zone.BATTLEFIELD, playerA, "Scryb Sprites");
        activateAbility(2, PhaseStep.PRECOMBAT_MAIN, playerB, "-2: Target player sacrifices", playerA);
        aiPlayStep(2, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(2, PhaseStep.BEGIN_COMBAT);
        execute();
        assertGraveyardCount(playerA, "Scryb Sprites", 1);
        assertPermanentCount(playerA, "Fire Elemental", 1);
        assertPermanentCount(playerA, "Grunn, the Lonely King", 1);
    }

    @Test
    public void takeLethalBeforeNextMainReply() {
        attackIntoReply(false, 5);
        assertWonTheGame(playerA);
    }

    @Test
    public void preserveSafeChoiceOnRepeatedTrigger() {
        setLife(playerA, 13);
        addCard(Zone.BATTLEFIELD, playerA, "Black Market Connections");
        setStopAt(3, PhaseStep.BEGIN_COMBAT);
        execute();
        // Six on the first resolution leaves seven. Taking all three
        // again would leave no surviving minimum choice on the next turn.
        assertLife(playerA, 4);
    }

    @Test
    public void avoidUnverifiedSetupInMainPhaseFallback() {
        addCard(Zone.BATTLEFIELD, playerA, "Island");
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.BATTLEFIELD, playerA, "Third Path Iconoclast", 2);
        addCard(Zone.HAND, playerA, "Galvanic Iteration");
        playMain();
        assertHandCount(playerA, "Galvanic Iteration", 1);
    }

    @Test
    public void holdExpiringSetupDuringOpposingResponse() {
        addCard(Zone.BATTLEFIELD, playerA, "Island", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        addCard(Zone.HAND, playerA, "Teferi, Hero of Dominaria");
        addCard(Zone.BATTLEFIELD, playerB, "Mountain");
        addCard(Zone.BATTLEFIELD, playerB, "Island");
        addCard(Zone.BATTLEFIELD, playerB, "Young Pyromancer");
        addCard(Zone.HAND, playerB, "Galvanic Iteration");
        castSpell(1, PhaseStep.POSTCOMBAT_MAIN, playerA, "Teferi, Hero of Dominaria");
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertHandCount(playerB, "Galvanic Iteration", 1);
    }

    @Test
    public void keepIndependentBenefitOfEmptyEntry() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        addCard(Zone.HAND, playerA, "Skyclave Apparition");
        playMain();
        assertPermanentCount(playerA, "Skyclave Apparition", 1);
    }

    @Test
    public void allowLegalContinuation() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 4);
        addCard(Zone.GRAVEYARD, playerA, "Lightning Bolt");
        addCard(Zone.HAND, playerA, "Mizzix's Mastery");
        setLife(playerB, 3);
        playMain();
        assertWonTheGame(playerA);
    }

    @Test
    public void preserveEmptyVariableDeployments() {
        addCard(Zone.HAND, playerA, "Hallowed Fountain");
        addCard(Zone.HAND, playerA, "Island");
        addCard(Zone.HAND, playerA, "Cranial Plating");
        addCard(Zone.HAND, playerA, "Urza, Lord High Artificer");
        addCard(Zone.HAND, playerA, "Walking Ballista");
        addCard(Zone.HAND, playerA, "Hangarback Walker");
        addCard(Zone.HAND, playerA, "Arcbound Worker");
        playMain();
        assertHandCount(playerA, "Walking Ballista", 1);
        assertHandCount(playerA, "Hangarback Walker", 1);
        assertPermanentCount(playerA, "Arcbound Worker", 1);
    }

    @Test
    public void saveTargetlessEntry() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains");
        addCard(Zone.BATTLEFIELD, playerB, "Forest");
        addCard(Zone.HAND, playerA, "Portable Hole");
        playMain();
        assertHandCount(playerA, "Portable Hole", 1);
    }

    @Test
    public void developBeforeComparingReplies() {
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Swamp");
        addCard(Zone.HAND, playerA, "Swamp");
        addCard(Zone.HAND, playerA, "Meren of Clan Nel Toth", 2);
        addCard(Zone.HAND, playerA, "Victimize");
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears", 3);
        playMain();
        assertPermanentCount(playerA, "Swamp", 2);
        assertPermanentCount(playerA, "Meren of Clan Nel Toth", 1);
    }

    @Test
    public void preserveResourceWhenFollowUpIsForbidden() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 4);
        addCard(Zone.BATTLEFIELD, playerA, "Third Path Iconoclast");
        addCard(Zone.BATTLEFIELD, playerB, "Teferi, Time Raveler");
        addCard(Zone.GRAVEYARD, playerA, "Lightning Bolt");
        addCard(Zone.HAND, playerA, "Mizzix's Mastery");
        playMain();
        assertHandCount(playerA, "Mizzix's Mastery", 1);
        assertGraveyardCount(playerA, "Lightning Bolt", 1);
    }

    private void playMain() {
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
    }

    @Test
    public void protectAgainstCostlyButNonlethalReply() {
        setLife(playerA, 13);
        setLife(playerB, 16);
        addCard(Zone.BATTLEFIELD, playerA, "Guardian of the Great Conduit");
        addCard(Zone.BATTLEFIELD, playerB, "Trained Armodon", 1, true);
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears", 2, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertTapped("Guardian of the Great Conduit", false);
        assertLife(playerB, 16);
    }

    @Test
    public void endStepWinEvenWhenCombatDamageIsPreventedByBlocking() {
        setLife(playerA, 35);
        addCard(Zone.BATTLEFIELD, playerA, "Angel of Destiny");
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Denial");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        block(1, playerB, "Wall of Denial", "Angel of Destiny");
        setStopAt(2, PhaseStep.UPKEEP);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void expendBlockerThatWouldBeSacrificedAtEndStep() {
        addCard(Zone.BATTLEFIELD, playerA, "Ancient Brontodon");
        addCard(Zone.BATTLEFIELD, playerB, "Ball Lightning");
        attack(1, playerA, "Ancient Brontodon");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 20);
        assertGraveyardCount(playerB, "Ball Lightning", 1);
    }

    @Test
    public void menaceNeedsBothBlockersToPreventLethal() {
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Boggart Brute");
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears", 2);
        attack(1, playerA, "Boggart Brute");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 2);
        assertGraveyardCount(playerA, "Boggart Brute", 1);
    }

    @Test
    public void oneCreatureCanBlockSeveralAttackers() {
        addCard(Zone.BATTLEFIELD, playerA, "Arbor Elf", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Glare");
        attack(1, playerA, "Arbor Elf");
        attack(1, playerA, "Arbor Elf");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 20);
        assertDamageReceived(playerB, "Wall of Glare", 2);
    }

    @Test
    public void attackWithOnlyTheEvasiveCreature() {
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerA, "Arbor Elf");
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        checkAttackers("only the flier", 1, playerA, "Wind Drake");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 18);
    }

    @Test
    public void endOfCombatDestructionMakesBlockingUnprofitable() {
        addCard(Zone.BATTLEFIELD, playerA, "Lowland Basilisk");
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon");
        attack(1, playerA, "Lowland Basilisk");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 19);
        assertPermanentCount(playerB, "Ancient Brontodon", 1);
    }

    @Test
    public void precombatPumpIsWorthCastingForLethalBeforeCleanup() {
        setLife(playerB, 4);
        addCard(Zone.BATTLEFIELD, playerA, "Forest");
        addCard(Zone.BATTLEFIELD, playerA, "Arbor Elf");
        addCard(Zone.HAND, playerA, "Giant Growth");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertWonTheGame(playerA);
        assertGraveyardCount(playerA, "Giant Growth", 1);
    }

    @Test
    public void reserveTheOnlyFlyingBlockerForTheFlier() {
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerB, "Serra Angel");
        addCard(Zone.BATTLEFIELD, playerB, "Deadbridge Goliath");
        attack(1, playerA, "Balduvian Bears");
        attack(1, playerA, "Wind Drake");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 20);
        assertGraveyardCount(playerA, "Balduvian Bears", 1);
        assertGraveyardCount(playerA, "Wind Drake", 1);
    }

    @Test
    public void keepBlockerAgainstTappedLethalAttacker() {
        setLife(playerA, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears", 1, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        checkAttackers("opposing Bear untaps and would be lethal", 1, playerA, "");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 20);
        assertTappedCount("Balduvian Bears", true, 1);
    }

    @Test
    public void vigilanceAllowsAttackAndDefense() {
        setLife(playerA, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Serra Angel");
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears", 1, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 16);
        assertTapped("Serra Angel", false);
    }

    @Test
    public void takeImmediateWinDespiteCounterattack() {
        setLife(playerA, 2);
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon", 1, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void keepFlyingBlockerAndAttackWithGroundCreature() {
        setLife(playerA, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Wind Drake", 1, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        checkAttackers("only the Drake can prevent lethal", 1, playerA, "Balduvian Bears");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 18);
    }

    @Test
    public void findLateFlierBeyondAttackSubsetLimit() {
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears", 8);
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Stone", 4);
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon", 2);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        checkAttackers("send the flier past the ground stall", 1, playerA, "Wind Drake");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 18);
    }

    @Test
    public void attackForLethalThroughMultipleBlocks() {
        setLife(playerB, 6);
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears", 8);
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Stone", 5);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void preserveUniqueFlyingDefenseOnWideBoard() {
        setLife(playerA, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerA, "Raging Goblin", 7);
        addCard(Zone.BATTLEFIELD, playerB, "Wind Drake", 1, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 13);
        assertTappedCount("Raging Goblin", true, 7);
    }

    @Test
    public void avoidThrowingSmallCreaturesIntoLargeBlockers() {
        addCard(Zone.BATTLEFIELD, playerA, "Raging Goblin", 6);
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon", 6);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        checkAttackers("no profitable attacks", 1, playerA, "");
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertTappedCount("Raging Goblin", false, 6);
    }

    @Test
    public void coverEveryAttackerWithOnlyOneFlyingBlocker() {
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears", 5);
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerB, "Serra Angel");
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Stone", 5);
        for (int i = 0; i < 5; i++) {
            attack(1, playerA, "Balduvian Bears");
        }
        attack(1, playerA, "Wind Drake");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 2);
        assertGraveyardCount(playerA, "Wind Drake", 1);
    }

    @Test
    public void accountForMenaceWhileCoveringOtherThreats() {
        setLife(playerB, 1);
        addCard(Zone.BATTLEFIELD, playerA, "Boggart Brute");
        addCard(Zone.BATTLEFIELD, playerA, "Raging Goblin", 3);
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears", 5);
        attack(1, playerA, "Boggart Brute");
        for (int i = 0; i < 3; i++) {
            attack(1, playerA, "Raging Goblin");
        }
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertLife(playerB, 1);
        assertGraveyardCount(playerA, "Boggart Brute", 1);
        assertGraveyardCount(playerA, "Raging Goblin", 3);
    }

    @Test
    public void pushNonlethalGroundDamagePastMultipleWalls() {
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears", 8);
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Stone", 4);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        assertTappedCount("Balduvian Bears", true, 8);
        assertLife(playerB, 12);
        assertPermanentCount(playerA, "Balduvian Bears", 8);
        assertPermanentCount(playerB, "Wall of Stone", 4);
    }

    @Test
    public void accountForNonlethalReturnDamageOnCrowdedBoard() {
        // A twelve-point reply is survivable, but costs nearly all our life.
        setLife(playerA, 13);
        addCard(Zone.BATTLEFIELD, playerA, "Raging Goblin", 3);
        addCard(Zone.BATTLEFIELD, playerB, "Rumbling Baloth", 3, true);
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
        org.junit.Assert.assertTrue(playerB.getLife() > 17);
        assertLife(playerA, 13);
        assertTappedCount("Rumbling Baloth", true, 3);
    }
}
