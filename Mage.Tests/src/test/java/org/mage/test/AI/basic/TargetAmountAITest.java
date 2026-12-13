package org.mage.test.AI.basic;

import mage.constants.PhaseStep;
import mage.constants.Zone;
import mage.counters.CounterType;
import org.junit.Assert;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithAIHelps;

/**
 * @author JayDi85
 */
public class TargetAmountAITest extends CardTestPlayerBaseWithAIHelps {

    @Test
    public void test_AI_ChooseTargets() {
        // Distribute four +1/+1 counters among any number of target creatures.
        addCard(Zone.HAND, playerA, "Blessings of Nature", 1); // {4}{G}
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 5);
        //
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears", 4); // 2/2
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears", 4); // 2/2

        // ai must choose by special dialog, not full simulation
        castSpell(1, PhaseStep.PRECOMBAT_MAIN, playerA, "Blessings of Nature");

        setStopAt(1, PhaseStep.END_TURN);
        setStrictChooseMode(false); // ai must choose
        execute();

        assertPowerToughness(playerA, "Balduvian Bears", 2 + 4, 2 + 4); // boost one creature (it's just a choose code, so can be different from simulation results)
    }

    @Test
    public void test_AI_SimulateTargets() {
        // warning, test depends on targets list optimization by AI

        // Distribute four +1/+1 counters among any number of target creatures.
        addCard(Zone.HAND, playerA, "Blessings of Nature", 1); // {4}{G}
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 5);
        //
        addCard(Zone.BATTLEFIELD, playerA, "Balduvian Bears", 4); // 2/2
        addCard(Zone.BATTLEFIELD, playerB, "Balduvian Bears", 4); // 2/2

        // Combat trades can favor different splits. All four counters should help the caster.
        aiPlayPriority(1, PhaseStep.PRECOMBAT_MAIN, playerA);

        setStopAt(1, PhaseStep.END_TURN);
        setStrictChooseMode(true);
        execute();

        Assert.assertEquals(4, currentGame.getBattlefield().getAllActivePermanents(playerA.getId()).stream()
                .filter(p -> p.getName().equals("Balduvian Bears"))
                .mapToInt(p -> p.getCounters(currentGame).getCount(CounterType.P1P1)).sum());
        Assert.assertEquals(0, currentGame.getBattlefield().getAllActivePermanents(playerB.getId()).stream()
                .mapToInt(p -> p.getCounters(currentGame).getCount(CounterType.P1P1)).sum());
    }

    @Test
    public void test_AI_TriggersTargets() {
        addCard(Zone.BATTLEFIELD, playerB, "Roaming Throne");
        addCard(Zone.HAND, playerA, "Acidic Slime");
        addCard(Zone.BATTLEFIELD, playerA, "Forest", 5);

        setChoice(playerB, "Bear");
        aiPlayPriority(1, PhaseStep.PRECOMBAT_MAIN, playerA);

        setStrictChooseMode(true);
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();

        assertPermanentCount(playerB, "Roaming Throne", 1);
        assertPermanentCount(playerA, "Acidic Slime", 1);
    }
}
