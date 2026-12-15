package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

public class MonteCarloDecisionTest extends CardTestPlayerBaseWithMonteCarloAIHelps {

    @Test
    public void attackAnOpenBoard() {
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Silvercoat Lion");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        setStrictChooseMode(true);
        execute();
        assertLife(playerB, 16);
    }

    @Test
    public void preserveTargetsAndDoNotReplaySimulationEffects() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain");
        addCard(Zone.HAND, playerA, "Lightning Bolt");
        addCard(Zone.HAND, playerB, "Forest");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        setStrictChooseMode(true);
        execute();
        assertLife(playerA, 20);
        assertLife(playerB, 17);
        assertGraveyardCount(playerA, "Lightning Bolt", 1);
        assertHandCount(playerB, "Forest", 1);
    }

    @Test
    public void playLandThenUseIt() {
        addCard(Zone.HAND, playerA, "Forest");
        addCard(Zone.HAND, playerA, "Llanowar Elves");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        setStrictChooseMode(true);
        execute();
        assertPermanentCount(playerA, "Forest", 1);
        assertPermanentCount(playerA, "Llanowar Elves", 1);
    }

    @Test
    public void oneBlockerCannotBlockMenace() {
        addCard(Zone.BATTLEFIELD, playerA, "Goblin Trailblazer");
        addCard(Zone.BATTLEFIELD, playerB, "Apex Devastator");
        attack(1, playerA, "Goblin Trailblazer");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        setStrictChooseMode(true);
        execute();
        assertLife(playerB, 18);
    }

    @Test
    public void spendAllAvailableManaForX() {
        addCard(Zone.BATTLEFIELD, playerA, "Mountain", 4);
        addCard(Zone.HAND, playerA, "Blaze");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        setStrictChooseMode(true);
        execute();
        assertLife(playerA, 20);
        assertLife(playerB, 17);
        assertGraveyardCount(playerA, "Blaze", 1);
    }

    @Test
    public void avoidLosingAnAttackerForNothing() {
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerB, "Apex Devastator");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        setStrictChooseMode(true);
        execute();
        assertPermanentCount(playerA, "Grizzly Bears", 1);
        assertLife(playerB, 20);
    }

    @Test
    public void oneCreatureCanBlockMultipleAttackersWhenAllowed() {
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Silvercoat Lion");
        addCard(Zone.BATTLEFIELD, playerB, "Wall of Glare");
        attack(1, playerA, "Grizzly Bears");
        attack(1, playerA, "Silvercoat Lion");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerB);
        setStopAt(1, PhaseStep.END_TURN);
        setStrictChooseMode(true);
        execute();
        assertLife(playerB, 20);
        assertPermanentCount(playerB, "Wall of Glare", 1);
    }
}
