package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

public class MonteCombatSafetyTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void holdTymaretAgainstFerox() {
        setLife(playerA, 16);
        addCard(Zone.BATTLEFIELD, playerA, "Tymaret, Chosen from Death");
        addCard(Zone.BATTLEFIELD, playerB, "Blisterpod");
        addCard(Zone.BATTLEFIELD, playerB, "Nullhide Ferox");
        playCombat();
        assertTapped("Tymaret, Chosen from Death", false);
        assertLife(playerB, 20);
    }

    @Test
    public void onlySendTheFlyer() {
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Wind Drake");
        addCard(Zone.BATTLEFIELD, playerB, "Craw Wurm");
        playCombat();
        assertTapped("Grizzly Bears", false);
        assertLife(playerB, 18);
    }

    @Test
    public void forceLethalThroughOneBlocker() {
        setLife(playerB, 2);
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Craw Wurm");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        block(1, playerB, "Craw Wurm", "Grizzly Bears");
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void winOnAttackTriggerBeforeBlocks() {
        setLife(playerB, 1);
        addCard(Zone.BATTLEFIELD, playerA, "Hellrider");
        addCard(Zone.BATTLEFIELD, playerB, "Craw Wurm");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void doNotPayToStripOpposingAbilitiesForNothing() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Nullhide Ferox");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertTappedCount("Swamp", false, 2);
    }

    private void playCombat() {
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
    }
}
