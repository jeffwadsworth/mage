package org.mage.test.AI.basic;

import mage.counters.CounterType;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;
import static mage.constants.Zone.*;
import static mage.constants.PhaseStep.*;

public class MadChoiceTest extends CardTestPlayerBaseWithAIHelps {

    private void go() {
        setStopAt(1, END_TURN);
        setStrictChooseMode(false);
        execute();
    }

    private void gate() {
        addCard(BATTLEFIELD, playerA, "Swamp", 3);
        addCard(HAND, playerA, "Gatekeeper of Malakir");
        addCard(BATTLEFIELD, playerB, "Dread Shade", 1, true);
        addCard(BATTLEFIELD, playerB, "Swamp", 3, true);
    }

    @Test
    public void selectsBeneficialOptionalPayment() {
        gate();
        aiPlayPriority(1, PRECOMBAT_MAIN, playerA);
        go();
        assertPermanentCount(playerA, "Gatekeeper of Malakir", 1);
        assertGraveyardCount(playerB, "Dread Shade", 1);
    }

    @Test
    public void unavailableOptionStillAllowsBaseAction() {
        addCard(BATTLEFIELD, playerA, "Swamp", 2);
        addCard(HAND, playerA, "Gatekeeper of Malakir");
        aiPlayPriority(1, PRECOMBAT_MAIN, playerA);
        go();
        assertPermanentCount(playerA, "Gatekeeper of Malakir", 1);
    }

    @Test
    public void immediateWinOutweighsResources() {
        setLife(playerB, 2);
        addCard(BATTLEFIELD, playerA, "Swamp", 2);
        addCard(HAND, playerA, "Sign in Blood");
        playerA.setAIPlayer(true);
        go();
        assertWonTheGame(playerA);
    }

    @Test
    public void repeatedCostWithOddBudget() {
        addCard(BATTLEFIELD, playerA, "Plains", 7);
        addCard(HAND, playerA, "Hangarback Walker", 2);
        aiPlayStep(1, PRECOMBAT_MAIN, playerA);
        go();
        assertPowerToughness(playerA, "Hangarback Walker", 3, 3);
    }

    @Test
    public void singleVariableCostKeepsFullAmount() {
        addCard(BATTLEFIELD, playerA, "Forest", 3);
        addCard(BATTLEFIELD, playerA, "Island", 3);
        addCard(HAND, playerA, "Hydroid Krasis");
        aiPlayPriority(1, PRECOMBAT_MAIN, playerA);
        go();
        assertPermanentCount(playerA, "Hydroid Krasis", 1);
        assertLife(playerA, 22);
    }

    @Test
    public void avoidsGivingOpponentTwoCards() {
        setLife(playerA, 14);
        setLife(playerB, 26);
        addCard(BATTLEFIELD, playerA, "Swamp", 5);
        addCard(HAND, playerA, "Sign in Blood", 2);
        addCard(HAND, playerA, "Disfigure");
        addCard(BATTLEFIELD, playerB, "Swamp", 3, true);
        addCard(BATTLEFIELD, playerB, "Swamp");
        addCard(HAND, playerB, "Drudge Skeletons");
        addCard(HAND, playerB, "Necropotence");
        addCard(HAND, playerB, "Sign in Blood");
        addCard(BATTLEFIELD, playerA, "Dread Shade");
        addCard(BATTLEFIELD, playerB, "Vampire Nighthawk", 1, true);
        addCard(BATTLEFIELD, playerB, "Vampire Nighthawk");
        aiPlayPriority(1, PRECOMBAT_MAIN, playerA);
        go();
        assertLife(playerB, 26);
    }

    @Test
    public void repeatedCostWithEvenBudget() {
        addCard(BATTLEFIELD, playerA, "Plains", 6);
        addCard(HAND, playerA, "Hangarback Walker");
        aiPlayPriority(1, PRECOMBAT_MAIN, playerA);
        go();
        assertPowerToughness(playerA, "Hangarback Walker", 3, 3);
    }

    @Test
    public void keepsOnlyBlockerAvailable() {
        setLife(playerA, 11);
        setLife(playerB, 22);
        addCard(BATTLEFIELD, playerA, "Steel Overseer");
        addCard(BATTLEFIELD, playerA, "Ancient Den", 2);
        addCard(BATTLEFIELD, playerA, "Plains", 3);
        addCard(HAND, playerA, "Plains", 3);
        addCard(HAND, playerA, "Basalt Monolith");
        addCard(BATTLEFIELD, playerB, "Swamp", 3, true);
        addCard(BATTLEFIELD, playerB, "Dread Shade", 2);
        addCard(BATTLEFIELD, playerB, "Gatekeeper of Malakir", 1, true);
        addCounters(1, UPKEEP, playerA, "Steel Overseer", CounterType.P1P1, 3);
        aiPlayPriority(1, UPKEEP, playerA);
        go();
        assertTapped("Steel Overseer", false);
    }
}
