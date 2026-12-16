package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

public class MonteAdaptiveTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    private void mainPhase() {
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerA);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
    }

    @Test
    public void holdEmptyExileSweep() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 4);
        addCard(Zone.HAND, playerA, "Extinction Event");
        mainPhase();
        assertHandCount(playerA, "Extinction Event", 1);
    }

    @Test
    public void useEffectiveSweep() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 4);
        addCard(Zone.HAND, playerA, "Day of Judgment");
        addCard(Zone.BATTLEFIELD, playerB, "Craw Wurm", 2);
        mainPhase();
        assertGraveyardCount(playerB, "Craw Wurm", 2);
    }

    @Test
    public void unrelatedCreatureOnStackIsNotAThreat() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Ravenous Harpy");
        addCard(Zone.BATTLEFIELD, playerB, "Plains", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Wild Griffin");
        addCard(Zone.HAND, playerB, "Ephemeral Shields");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Ravenous Harpy");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertHandCount(playerB, "Ephemeral Shields", 1);
        assertPermanentCount(playerA, "Ravenous Harpy", 1);
    }

    @Test
    public void protectCreatureFromRealRemoval() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 2);
        addCard(Zone.HAND, playerA, "Doom Blade");
        addCard(Zone.BATTLEFIELD, playerB, "Plains", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Serra Angel");
        addCard(Zone.HAND, playerB, "Ephemeral Shields");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Doom Blade", "Serra Angel");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertPermanentCount(playerB, "Serra Angel", 1);
        assertGraveyardCount(playerB, "Ephemeral Shields", 1);
    }

    @Test
    public void noFlyingForEmptyBoard() {
        addCard(Zone.BATTLEFIELD, playerA, "Spectacular Spider-Man");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        mainPhase();
        assertTappedCount("Plains", false, 3);
    }

    @Test
    public void buyEvasionOnlyOnceForLethal() {
        setLife(playerB, 3);
        addCard(Zone.BATTLEFIELD, playerA, "Spectacular Spider-Man");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 3);
        addCard(Zone.BATTLEFIELD, playerB, "Craw Wurm");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.END_COMBAT, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
        assertTappedCount("Plains", true, 1);
    }

    @Test
    public void takeFullOpenAttack() {
        addCard(Zone.BATTLEFIELD, playerA, "Dust Animus");
        addCard(Zone.BATTLEFIELD, playerA, "Silverchase Fox");
        addCard(Zone.BATTLEFIELD, playerA, "Sun-Blessed Healer");
        aiPlayStep(1, PhaseStep.DECLARE_ATTACKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertLife(playerB, 13);
    }

    @Test
    public void dashToDeliverLethalDamage() {
        setLife(playerB, 5);
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 4);
        addCard(Zone.HAND, playerA, "Pitiless Horde");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.END_COMBAT, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
    }

    @Test
    public void avoidTemporaryAttackWhenBlocked() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 4);
        addCard(Zone.HAND, playerA, "Pitiless Horde");
        addCard(Zone.BATTLEFIELD, playerB, "Colossal Dreadmaw");
        mainPhase();
        // Holding or paying the regular cost both leave at least one land.
        org.junit.Assert.assertTrue(currentGame.getBattlefield().getAllActivePermanents(playerA.getId())
                .stream().anyMatch(p -> p.isLand(currentGame) && !p.isTapped()));
    }

    @Test
    public void doNotProtectFromExile() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains");
        addCard(Zone.HAND, playerA, "Swords to Plowshares");
        addCard(Zone.BATTLEFIELD, playerB, "Plains", 2);
        addCard(Zone.BATTLEFIELD, playerB, "Serra Angel");
        addCard(Zone.HAND, playerB, "Ephemeral Shields");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Swords to Plowshares", "Serra Angel");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertHandCount(playerB, "Ephemeral Shields", 1);
        assertExileCount(playerB, "Serra Angel", 1);
    }

    @Test
    public void regenerateInResponseToDestruction() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Murder");
        addCard(Zone.BATTLEFIELD, playerB, "Swamp");
        addCard(Zone.BATTLEFIELD, playerB, "Skeletal Wurm");
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Murder", "Skeletal Wurm");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, playerB);
        setStopAt(1, PhaseStep.BEGIN_COMBAT);
        execute();
        assertPermanentCount(playerB, "Skeletal Wurm", 1);
        assertTappedCount("Skeletal Wurm", true, 1);
    }

    @Test
    public void noSpeculativeRegeneration() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 2);
        addCard(Zone.BATTLEFIELD, playerA, "Skeletal Wurm");
        mainPhase();
        assertTappedCount("Swamp", false, 2);
    }

    @Test
    public void takeOpenLethalBeforeSpendingMana() {
        setLife(playerB, 4);
        addCard(Zone.BATTLEFIELD, playerA, "Nightmare Shepherd");
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 3);
        addCard(Zone.HAND, playerA, "Murder");
        addCard(Zone.BATTLEFIELD, playerB, "Craw Wurm");
        aiPlayStep(1, PhaseStep.PRECOMBAT_MAIN, PhaseStep.END_COMBAT, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertWonTheGame(playerA);
        assertHandCount(playerA, "Murder", 1);
    }

    @Test
    public void protectAfterBlockersWhenDamageWouldKill() {
        addCard(Zone.BATTLEFIELD, playerA, "Grizzly Bears");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 2);
        addCard(Zone.HAND, playerA, "Ephemeral Shields");
        addCard(Zone.BATTLEFIELD, playerB, "Silvercoat Lion");
        attack(1, playerA, "Grizzly Bears");
        block(1, playerB, "Silvercoat Lion", "Grizzly Bears");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerA, "Grizzly Bears", 1);
        assertGraveyardCount(playerB, "Silvercoat Lion", 1);
        assertGraveyardCount(playerA, "Ephemeral Shields", 1);
    }

    @Test
    public void saveProtectionWhenDamageIsHarmless() {
        addCard(Zone.BATTLEFIELD, playerA, "Craw Wurm");
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 2);
        addCard(Zone.HAND, playerA, "Ephemeral Shields");
        addCard(Zone.BATTLEFIELD, playerB, "Silvercoat Lion");
        attack(1, playerA, "Craw Wurm");
        block(1, playerB, "Silvercoat Lion", "Craw Wurm");
        aiPlayStep(1, PhaseStep.DECLARE_BLOCKERS, playerA);
        setStopAt(1, PhaseStep.END_TURN);
        execute();
        assertPermanentCount(playerA, "Craw Wurm", 1);
        assertHandCount(playerA, "Ephemeral Shields", 1);
    }
}
