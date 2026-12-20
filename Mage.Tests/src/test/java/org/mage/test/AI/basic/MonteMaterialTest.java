package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

public class MonteMaterialTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void stopBeforeOptionalModeWouldLose() {
        setLife(playerA, 6);
        addCard(Zone.BATTLEFIELD, playerA, "Black Market Connections");
        mainPhase();
        org.junit.Assert.assertTrue(playerA.getLife() > 0);
        assertPermanentCount(playerA, "Treasure Token", 1);
    }

    @Test
    public void avoidMarginalExtraPaymentWithFullHand() {
        setLife(playerA, 4);
        addCard(Zone.HAND, playerA, "Swamp", 8);
        addCard(Zone.BATTLEFIELD, playerA, "Black Market Connections");
        mainPhase();
        assertLife(playerA, 3);
    }

    @Test
    public void keepAdditionalModesWhenSafe() {
        addCard(Zone.BATTLEFIELD, playerA, "Black Market Connections");
        mainPhase();
        assertLife(playerA, 14);
        assertPermanentCount(playerA, "Shapeshifter Token", 1);
    }

    @Test
    public void compareRevealedOptionsWithoutCastingCostDiscount() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 5);
        addCard(Zone.HAND, playerA, "Treacherous Urge");
        addCard(Zone.HAND, playerB, "Deathmask Nezumi");
        addCard(Zone.HAND, playerB, "Rune-Scarred Demon");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Treacherous Urge", playerB);
        mainPhase();
        assertPermanentCount(playerA, "Rune-Scarred Demon", 1);
        assertHandCount(playerB, "Deathmask Nezumi", 1);
    }

    @Test
    public void preserveWinningBoardWithRedundantAttackers() {
        setLife(playerB, 3);
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears", 5);
        addCard(Zone.BATTLEFIELD, playerA, "Black Market Connections");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 2);
        addCard(Zone.HAND, playerA, "Infernal Grasp");
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Wood");
        mainPhase();
        assertPermanentCount(playerA, "Grizzly Bears", 5);
        assertLife(playerA, 14);
    }

    @Test
    public void keepBodyInsteadOfTradingForUnverifiedProgress() {
        addCard(Zone.BATTLEFIELD, playerA, "Lord of the Forsaken");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp");
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerA, "Grizzly Bears", 1);
    }

    @Test
    public void doNotRelyOnOpponentAcceptingOptionalLoss() {
        addCard(Zone.BATTLEFIELD, playerA, "Lord of the Forsaken");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp");
        addCard(Zone.BATTLEFIELD, playerB, "Toshiro Umezawa");
        addCard(Zone.BATTLEFIELD, playerB, "Swamp", 4);
        addCard(Zone.GRAVEYARD, playerB, "Crushing Disappointment");
        setLife(playerB, 2);
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerA, "Grizzly Bears", 1);
        assertLife(playerB, 2);
    }

    @Test
    public void doNotSpendReturnedBodyAgainForNoGain() {
        addCard(Zone.BATTLEFIELD, playerA, "Lord of the Forsaken");
        addCard(Zone.BATTLEFIELD, playerA, "Infernal Vessel");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Innocent Blood");
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears");
        setChoice(playerA, "Infernal Vessel");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Innocent Blood");
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerA, "Infernal Vessel", 1);
        assertCounterCount(playerA, "Infernal Vessel", mage.counters.CounterType.P1P1, 2);
    }

    @Test
    public void useOtherwiseIdleResourcesForSelection() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 6);
        addCard(Zone.HAND, playerA, "Increasing Ambition");
        addCard(Zone.LIBRARY, playerA, "Grizzly Bears");
        addCard(Zone.LIBRARY, playerA, "Rune-Scarred Demon");
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertGraveyardCount(playerA, "Increasing Ambition", 1);
    }

    @Test
    public void preserveOptionsBeforeDraw() {
        addCard(Zone.BATTLEFIELD, playerB, "Swamp", 6);
        addCard(Zone.HAND, playerB, "Haunting Voyage");
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears", 3);
        setLife(playerB, 8);
        playerB.setAIPlayer(true);
        setStopAt(2, PhaseStep.DRAW);
        execute();
        assertHandCount(playerB, "Haunting Voyage", 1);
        assertTappedCount("Swamp", false, 6);
    }

    private void mainPhase() {
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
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
    public void spendSetupWhenItEnablesAWin() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Island");
        addCard(Zone.HAND, playerA, "Galvanic Iteration");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        setLife(playerB, 6);
        mainPhase();
        assertWonTheGame(playerA);
    }

    @Test
    public void saveTargetlessEntry() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains");
        addCard(Zone.HAND, playerA, "Portable Hole");
        mainPhase();
        assertHandCount(playerA, "Portable Hole", 1);
    }

    @Test
    public void waitForFollowUpInsteadOfSpendingSetupAlone() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.BATTLEFIELD, playerA, "Island");
        addCard(Zone.BATTLEFIELD, playerA, "Young Pyromancer");
        addCard(Zone.HAND, playerA, "Galvanic Iteration");
        mainPhase();
        assertHandCount(playerA, "Galvanic Iteration", 1);
    }

    @Test
    public void chooseDamageAndDrawRecipientsIndependently() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 3);
        addCard(Zone.BATTLEFIELD, playerA, "Island", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Llanowar Elves");
        addCard(Zone.HAND, playerA, "Expansion // Explosion");
        mainPhase();
        assertLife(playerA, 20);
        assertGraveyardCount(playerB, "Llanowar Elves", 1);
    }

    @Test
    public void clearBlockerBeforeLargeDeclarationInsteadOfAssumingSampledLethal() {
        setLife(playerB, 4);
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 5);
        addCard(Zone.BATTLEFIELD, playerA, "Rumbling Baloth", 3);
        addCard(Zone.BATTLEFIELD, playerA, "Ornithopter", 5);
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears", 3);
        addCard(Zone.HAND, playerA, "Prey Upon");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.END_COMBAT, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertHandCount(playerA, "Prey Upon", 0);
        assertWonTheGame(playerA);
    }

    @Test
    public void doNotBuyAnUnusableTemporaryChangeWhileDefending() {
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Cavern Stomper");
        addCard(Zone.BATTLEFIELD, playerB, "Forest", 4);
        aiPlayStep(1, PhaseStep.BEGIN_COMBAT, playerB);
        setStopAt(1, PhaseStep.DECLARE_ATTACKERS);
        execute();
        assertTappedCount("Forest", false, 4);
    }

    @Test
    public void takeFreeProgressWhenRolloutsTie() {
        addCard(Zone.BATTLEFIELD, playerA, "Nissa Revane");
        mainPhase();
        assertCounterCount(playerA, "Nissa Revane", mage.counters.CounterType.LOYALTY, 3);
    }

    @Test
    public void doNotFeedLargeFlyerToCounterAbility() {
        addCard(Zone.BATTLEFIELD, playerA, "Ravenous Harpy");
        addCard(Zone.BATTLEFIELD, playerA, "Demon of Dark Schemes");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp");
        mainPhase();
        assertPermanentCount(playerA, "Demon of Dark Schemes", 1);
        assertTapped("Swamp", false);
    }

    @Test
    public void sacrificeForLethalStillWorks() {
        setLife(playerB, 1);
        addCard(Zone.BATTLEFIELD, playerA, "Mogg Fanatic");
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void doNotProtectAnEnemy() {
        addCard(Zone.BATTLEFIELD, playerB, "Elderfang Ritualist");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 2);
        addCard(Zone.HAND, playerA, "Ephemeral Shields");
        mainPhase();
        assertHandCount(playerA, "Ephemeral Shields", 1);
    }

    @Test
    public void doNotShootOwnFlyerForLife() {
        addCard(Zone.BATTLEFIELD, playerA, "Nightmare Shepherd");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Essence Extraction");
        mainPhase();
        assertHandCount(playerA, "Essence Extraction", 1);
    }

    @Test
    public void doNotDestroyOwnUnblockedAttackerForLife() {
        addCard(Zone.BATTLEFIELD, playerA, "Silverchase Fox");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 2);
        addCard(Zone.HAND, playerA, "Razor Rings");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertLife(playerB, 18);
        assertHandCount(playerA, "Razor Rings", 1);
        assertPermanentCount(playerA, "Silverchase Fox", 1);
    }

    @Test
    public void doNotSacrificeOnlyCreatureToProtectEmptyBoard() {
        addCard(Zone.BATTLEFIELD, playerA, "Spectacular Spider-Man");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        aiPlayStep(1, PhaseStep.POSTCOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerA, "Spectacular Spider-Man", 1);
    }

    @Test
    public void removeBlockerAndAttack() {
        addCard(Zone.BATTLEFIELD, playerA, "Serra Angel");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 5);
        addCard(Zone.HAND, playerA, "Lich's Caress");
        addCard(Zone.BATTLEFIELD, playerB, "Guardian of Ghirapur");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.END_COMBAT, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertGraveyardCount(playerB, "Guardian of Ghirapur", 1);
        assertLife(playerB, 16);
    }

    @Test
    public void stillKillRivalCreature() {
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Essence Extraction");
        mainPhase();
        assertGraveyardCount(playerB, "Grizzly Bears", 1);
    }

    @Test
    public void doNotSpendTeamBoostWithoutAnAttacker() {
        addCard(Zone.BATTLEFIELD, playerA, "Wall of Omens");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        addCard(Zone.HAND, playerA, "Righteous Charge");
        mainPhase();
        assertHandCount(playerA, "Righteous Charge", 1);
    }

    @Test
    public void holdTeamBoostWhenOnlyAttackDiesForNothing() {
        addCard(Zone.BATTLEFIELD, playerA, "Memnite");
        addCard(Zone.BATTLEFIELD, playerB, "Ancient Brontodon");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        addCard(Zone.HAND, playerA, "Righteous Charge");
        mainPhase();
        assertHandCount(playerA, "Righteous Charge", 1);
    }

    @Test
    public void attackWithUsefulTeamBoostForLethal() {
        setLife(playerB, 6);
        addCard(Zone.BATTLEFIELD, playerA, "Memnite", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        addCard(Zone.HAND, playerA, "Righteous Charge");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.END_COMBAT, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void keepInvestedBoardAgainstSmallEnemy() {
        addCard(Zone.BATTLEFIELD, playerA, "Ancient Brontodon");
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 4);
        addCard(Zone.HAND, playerA, "Wrath of God");
        mainPhase();
        assertHandCount(playerA, "Wrath of God", 1);
        assertPermanentCount(playerA, "Ancient Brontodon", 1);
    }

    @Test
    public void negativeBoostCanStillKillEnemy() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp");
        addCard(Zone.HAND, playerA, "Disfigure");
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears");
        mainPhase();
        assertGraveyardCount(playerB, "Grizzly Bears", 1);
    }

    @Test
    public void holdZeroPowerManaCreature() {
        addCard(Zone.BATTLEFIELD, playerA, "Birds of Paradise");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertTapped("Birds of Paradise", false);
    }

    @Test
    public void stillAttackForExaltedBonus() {
        addCard(Zone.BATTLEFIELD, playerA, "Noble Hierarch");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertLife(playerB, 19);
    }

    @Test
    public void blockRatherThanLoseToDeathtouch() {
        setLife(playerB, 3);
        addCard(Zone.BATTLEFIELD, playerA, "Shambling Attendants");
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears");
        attack(1, playerA, "Shambling Attendants");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertLife(playerB, 3);
        assertGraveyardCount(playerB, "Grizzly Bears", 1);
    }

    @Test
    public void preferTakingThreeToLosingTwoCreaturesToDeathtouch() {
        addCard(Zone.BATTLEFIELD, playerA, "Shambling Attendants");
        addCard(Zone.BATTLEFIELD, playerB, "Serra Angel");
        addCard(Zone.BATTLEFIELD, playerB, "Grizzly Bears");
        attack(1, playerA, "Shambling Attendants");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerB, "Serra Angel", 1);
        assertPermanentCount(playerB, "Grizzly Bears", 1);
    }
}
