package org.mage.test.cards.continuous;

import mage.abilities.Ability;
import mage.abilities.keyword.StartYourEnginesAbility;
import mage.constants.CardType;
import mage.constants.PhaseStep;
import mage.constants.SubType;
import mage.constants.Zone;
import mage.game.permanent.Permanent;
import org.junit.Assert;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBase;

import static mage.constants.PhaseStep.PRECOMBAT_MAIN;

/** CR 613.6. Resolve each spell separately, tracking duplicate cards by identity. */
public class TimestampTrialsTest extends CardTestPlayerBase {

    private static final String FIRST = "@first";
    private static final String SECOND = "@second";

    private void cast(String name) {
        castSpell(1, PRECOMBAT_MAIN, playerA, name, true);
    }

    private void target(String spell, String permanent) {
        castSpell(1, PRECOMBAT_MAIN, playerA, spell, permanent, true);
    }

    private void stats(String step, String permanent, int size) {
        checkPT(step, 1, PRECOMBAT_MAIN, playerA, permanent, size, size);
    }

    private void creature(String step, String permanent, boolean expected) {
        checkType(step, 1, PRECOMBAT_MAIN, playerA, permanent, CardType.CREATURE, expected);
    }

    private void finish() {
        setStrictChooseMode(true);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    private void screenshotSequence() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 22);
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 8);
        // Hand order deliberately differs from resolution order.
        addCard(Zone.HAND, playerA, "Humility");
        addCard(Zone.HAND, playerA, "Opalescence" + FIRST);
        addCard(Zone.HAND, playerA, "Opalescence" + SECOND);
        addCard(Zone.HAND, playerA, "Worship");
        addCard(Zone.HAND, playerA, "Gas Guzzler");

        cast("Opalescence");
        cast("Humility");
        creature("cannot animate itself", FIRST, false);
        stats("before second copy", "Humility", 1);
        cast("Opalescence");
        stats("after second copy", FIRST, 4);
        stats("after second copy", SECOND, 1);
        cast("Worship");
        stats("after Worship", SECOND, 1);
        cast("Gas Guzzler");
        stats("after Gas Guzzler", SECOND, 1);
    }

    @Test
    public void sameControllerSameTurn() {
        screenshotSequence();
        finish();
        assertPowerToughness(playerA, FIRST, 4, 4);
        assertPowerToughness(playerA, "Humility", 4, 4);
        assertPowerToughness(playerA, SECOND, 1, 1);
        assertPowerToughness(playerA, "Worship", 4, 4);
        assertPowerToughness(playerA, "Gas Guzzler", 1, 1);
        for (String name : new String[]{FIRST, "Humility", SECOND, "Worship", "Gas Guzzler"}) {
            assertAbilityCount(playerA, name, Ability.class, 0);
        }
    }

    @Test
    public void returningObjectsReceiveNewTimestamps() {
        addCard(Zone.HAND, playerA, "Flicker of Fate", 2);
        addCard(Zone.HAND, playerA, "Disenchant");
        screenshotSequence();
        target("Flicker of Fate", FIRST);
        // Humility is now older than both copies. Each sets the other to 4/4.
        stats("first returned", FIRST, 4);
        stats("first returned", "Humility", 4);
        stats("first returned", "Worship", 4);
        stats("first returned", "Gas Guzzler", 1);
        stats("first returned", SECOND, 4);
        target("Flicker of Fate", "Humility");
        for (String name : new String[]{FIRST, "Humility", SECOND, "Worship", "Gas Guzzler"}) {
            stats("Humility returned", name, 1);
        }
        target("Disenchant", "Humility");
        finish();
        assertGraveyardCount(playerA, "Humility", 1);
        assertPowerToughness(playerA, FIRST, 4, 4);
        assertPowerToughness(playerA, SECOND, 4, 4);
        assertPowerToughness(playerA, "Worship", 4, 4);
        assertPowerToughness(playerA, "Gas Guzzler", 2, 1);
        assertAbilityCount(playerA, "Gas Guzzler", StartYourEnginesAbility.class, 1);
    }

    @Test
    public void reverseTheTwoCopiesAroundHumility() {
        addCard(Zone.HAND, playerA, "Flicker of Fate", 2);
        screenshotSequence();
        target("Flicker of Fate", "Humility");
        stats("Humility newest", FIRST, 1);
        stats("Humility newest", SECOND, 1);
        target("Flicker of Fate", FIRST);
        finish();
        // Second, Humility, first. The original first copy is now the only 1/1 enchantment.
        assertPowerToughness(playerA, FIRST, 1, 1);
        assertPowerToughness(playerA, SECOND, 4, 4);
        assertPowerToughness(playerA, "Humility", 4, 4);
        assertPowerToughness(playerA, "Worship", 4, 4);
    }

    @Test
    public void removeLaterOpalescence() {
        removeCopy(SECOND, FIRST, 1);
    }

    @Test
    public void removeEarlierOpalescence() {
        removeCopy(FIRST, SECOND, 4);
    }

    private void removeCopy(String removed, String remaining, int size) {
        addCard(Zone.HAND, playerA, "Disenchant");
        screenshotSequence();
        target("Disenchant", removed);
        creature("only copy left", remaining, false);
        finish();
        assertGraveyardCount(playerA, "Opalescence", 1);
        assertPowerToughness(playerA, "Humility", size, size);
        assertPowerToughness(playerA, "Worship", size, size);
    }

    @Test
    public void anthemCannotStartInLayerSevenAfterLosingItsAbility() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 14);
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 8);
        for (String name : new String[]{"Opalescence", "Humility", "Glorious Anthem", "Disenchant", "Gas Guzzler"}) {
            addCard(Zone.HAND, playerA, name);
        }
        cast("Opalescence");
        cast("Humility");
        cast("Glorious Anthem");
        stats("ability removed", "Humility", 1);
        stats("ability removed", "Glorious Anthem", 1);
        target("Disenchant", "Humility");
        stats("ability restored", "Glorious Anthem", 4);
        cast("Gas Guzzler");
        finish();
        assertPowerToughness(playerA, "Gas Guzzler", 3, 2);
    }

    @Test
    public void urborgStillMakesSwampsUnderHumility() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 8);
        addCard(Zone.BATTLEFIELD, playerB, "Island");
        addCard(Zone.HAND, playerA, "Urborg, Tomb of Yawgmoth");
        addCard(Zone.HAND, playerA, "Kormus Bell");
        addCard(Zone.HAND, playerA, "Humility");
        playLand(1, PRECOMBAT_MAIN, playerA, "Urborg, Tomb of Yawgmoth");
        cast("Kormus Bell");
        stats("before Humility", "Plains", 1);
        cast("Humility");
        finish();
        assertPermanentCount(playerA, "Humility", 1);
        assertPowerToughness(playerA, "Plains", 1, 1);
        assertPowerToughness(playerA, "Urborg, Tomb of Yawgmoth", 1, 1);
        assertPowerToughness(playerB, "Island", 1, 1);
        for (Permanent permanent : currentGame.getBattlefield().getAllActivePermanents()) {
            if (permanent.isLand(currentGame)) {
                Assert.assertTrue(permanent.hasSubtype(SubType.SWAMP, currentGame));
                Assert.assertTrue(permanent.isCreature(currentGame));
                Assert.assertTrue(permanent.getAbilities(currentGame).isEmpty());
            }
        }
    }

    @Test
    public void starfieldCrossesFiveEnchantmentsInBothDirections() {
        addCard(Zone.BATTLEFIELD, playerA, "Plains", 24);
        for (String name : new String[]{"Starfield of Nyx", "Worship", "Glorious Anthem",
                "Oblivion Ring@one", "Oblivion Ring@two", "Disenchant", "Grizzly Bears", "Silvercoat Lion"}) {
            addCard(Zone.HAND, playerA, name);
        }
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 2);
        cast("Grizzly Bears");
        cast("Silvercoat Lion");
        cast("Starfield of Nyx");
        cast("Worship");
        cast("Glorious Anthem");
        cast("Oblivion Ring");
        addTarget(playerA, "Grizzly Bears");
        for (String name : new String[]{"Starfield of Nyx", "Worship", "Glorious Anthem", "@one"}) {
            creature("four enchantments", name, false);
        }
        cast("Oblivion Ring");
        addTarget(playerA, "Silvercoat Lion");
        creature("five enchantments", "Starfield of Nyx", false);
        stats("five enchantments", "Worship", 5);
        stats("five enchantments", "Glorious Anthem", 4);
        stats("five enchantments", "@one", 4);
        stats("five enchantments", "@two", 4);
        target("Disenchant", "@two");
        finish();
        assertPermanentCount(playerA, "Oblivion Ring", 1);
        assertType("Starfield of Nyx", CardType.CREATURE, false);
        assertType("Worship", CardType.CREATURE, false);
        assertType("Glorious Anthem", CardType.CREATURE, false);
        assertType("Oblivion Ring", CardType.CREATURE, false);
        assertPermanentCount(playerA, "Silvercoat Lion", 1);
    }
}
