package mage.player.ai;

import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

import static mage.constants.PhaseStep.*;
import static mage.constants.Zone.*;
import static org.junit.Assert.assertEquals;

public class MadResponseTest extends CardTestPlayerBaseWithAIHelps {
    @Test
    public void preserveResourcesOnUnrelatedStack() {
        addCard(BATTLEFIELD, playerA, "Steel Overseer");
        addCard(BATTLEFIELD, playerA, "Myr Retriever");
        addCard(BATTLEFIELD, playerA, "Forest", 2);
        addCard(HAND, playerA, "Grizzly Bears");
        castSpell(1, PRECOMBAT_MAIN, playerA, "Grizzly Bears");
        respond();
        assertEquals(0, tappedSources());
    }

    @Test
    public void oneResponseSavesPermanent() {
        addCard(BATTLEFIELD, playerA, "Mountain");
        addCard(HAND, playerA, "Lightning Bolt");
        castSpell(1, PRECOMBAT_MAIN, playerA, "Lightning Bolt", "Drudge Skeletons");
        respond();
        assertEquals(1, tappedSources());
        assertPermanentCount(playerB, "Drudge Skeletons", 1);
    }

    @Test
    public void onePaymentStillProtectsAgainstCombatDamage() {
        addCard(BATTLEFIELD, playerA, "Drudge Skeletons");
        addCard(BATTLEFIELD, playerA, "Swamp", 4);
        addCard(BATTLEFIELD, playerB, "Grizzly Bears");
        attack(1, playerA, "Drudge Skeletons");
        block(1, playerB, "Grizzly Bears", "Drudge Skeletons");
        aiPlayStep(1, DECLARE_BLOCKERS, playerA);
        setStopAt(1, POSTCOMBAT_MAIN);
        execute();
        assertPermanentCount(playerA, "Drudge Skeletons", 1);
        assertEquals(1, currentGame.getBattlefield().getAllActivePermanents(playerA.getId()).stream()
                .filter(p -> p.isLand(currentGame) && p.isTapped()).count());
    }

    private void respond() {
        addCard(BATTLEFIELD, playerB, "Drudge Skeletons");
        addCard(BATTLEFIELD, playerB, "Swamp", 5);
        playerB.setAIPlayer(true);
        setStopAt(1, POSTCOMBAT_MAIN);
        execute();
    }

    private long tappedSources() {
        return currentGame.getBattlefield().getAllActivePermanents(playerB.getId()).stream()
                .filter(p -> p.isLand(currentGame) && p.isTapped()).count();
    }
}
