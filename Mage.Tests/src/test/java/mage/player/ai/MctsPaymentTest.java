package mage.player.ai;

import mage.abilities.Ability;
import mage.constants.PhaseStep;
import mage.constants.RangeOfInfluence;
import mage.constants.Zone;
import mage.game.Game;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBaseWithMonteCarloAIHelps;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public class MctsPaymentTest extends CardTestPlayerBaseWithMonteCarloAIHelps {
    @Test
    public void waitForResolutionAndCountPendingCards() {
        addCard(Zone.BATTLEFIELD, playerA, "Necropotence");
        addCard(Zone.HAND, playerA, "Swamp", 6);
        addCard(Zone.LIBRARY, playerA, "Swamp", 5);
        runCode("test payment", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            MCTSPlayer ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            MCTSNodeNextAction move = PriorityNextAction.choices(ai, sim).stream()
                    .filter(m -> m instanceof PriorityNextAction && ((PriorityNextAction) m).spendsResources())
                    .findFirst().get();
            assertTrue(move.apply(ai, sim));
            assertEquals(19, ai.getLife());
            assertFalse(PriorityNextAction.choices(ai, sim).stream().anyMatch(m -> m.key.equals(move.key)));
            sim.getStack().resolve(sim);
            assertFalse(sim.getState().getDelayed().isEmpty());
            assertFalse(PriorityNextAction.choices(ai, sim).stream().anyMatch(m -> m.key.equals(move.key)));
            ai.setMaxHandSize(8);
            assertTrue(PriorityNextAction.choices(ai, sim).stream().anyMatch(m -> m.key.equals(move.key)));
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void announceTheSearchedCost() {
        addCard(Zone.BATTLEFIELD, playerA, "Swamp", 10);
        addCard(Zone.HAND, playerA, "Necrologia");
        addCard(Zone.HAND, playerA, "Insidious Dreams");
        addCard(Zone.HAND, playerA, "Swamp", 2);
        runCode("choose X", 1, PhaseStep.END_TURN, playerA, (info, player, game) -> {
            Game sim = game.createSimulationForAI();
            MCTSPlayer ai = new SimulatedPlayerMCTS(sim.getPlayer(player.getId()), true);
            sim.getState().getPlayers().put(ai.getId(), ai);
            ComputerPlayerMCTS live = new ComputerPlayerMCTS("MC", RangeOfInfluence.ONE, 1);
            for (String name : new String[]{"Necrologia", "Insidious Dreams"}) {
                List<Ability> moves = ai.getPlayableOptions(sim).stream()
                        .filter(a -> PriorityNextAction.payment(a) != null
                                && name.equals(sim.getCard(a.getSourceId()).getName())).collect(Collectors.toList());
                assertTrue(name, moves.size() >= 2);
                Game cast = sim.createSimulationForAI();
                Ability two = moves.stream().filter(a -> PriorityNextAction.payment(a) == 2).findFirst().get();
                assertTrue(name, new PriorityNextAction(ai.getId(), (mage.abilities.ActivatedAbility) two)
                        .apply(cast.getPlayer(ai.getId()), cast));
                assertEquals(name, name.equals("Necrologia") ? 18 : 20, cast.getPlayer(ai.getId()).getLife());
                assertEquals(name, name.equals("Necrologia") ? 3 : 1, cast.getPlayer(ai.getId()).getHand().size());
                for (Ability move : moves) {
                    int x = PriorityNextAction.payment(move);
                    assertTrue(x >= 0 && x <= (name.equals("Necrologia") ? 19 : 3));
                    assertEquals(x, ai.announceX(0, 20, "", sim, move.copy(), false));
                    assertEquals(x, live.announceX(0, 20, "", sim, move.copy(), false));
                }
            }
        });
        setStopAt(2, PhaseStep.UPKEEP);
        execute();
    }

    @Test
    public void refillAnEmptyHandButDoNotOverfill() {
        addCard(Zone.BATTLEFIELD, playerA, "Necropotence");
        addCard(Zone.LIBRARY, playerA, "Swamp", 10);
        runCode("refill", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MCTSNodeNextAction choice = new MCTSExecutor(player.getId(), 3)
                    .search(game, MCTSPlayer.NextAction.PRIORITY);
            assertNotNull(choice);
            assertFalse(choice.isPass());
            assertEquals(20, player.getLife());
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void avoidUnsafeLifePayments() {
        setLife(playerA, 4);
        addCard(Zone.BATTLEFIELD, playerA, "Necropotence");
        addCard(Zone.LIBRARY, playerA, "Swamp", 8);
        runCode("protect life", 1, PhaseStep.PRECOMBAT_MAIN, playerA, (info, player, game) -> {
            MCTSNodeNextAction choice = new MCTSExecutor(player.getId(), 1)
                    .search(game, MCTSPlayer.NextAction.PRIORITY);
            assertTrue(choice == null || choice.isPass());
            assertEquals(4, player.getLife());
        });
        setStopAt(1, PhaseStep.POSTCOMBAT_MAIN);
        execute();
    }

    @Test
    public void passingWinsTiesAndNoise() {
        MCTSNode pass = new MCTSNode(null);
        MCTSNode pay = new MCTSNode(null);
        pass.backpropagate(0.5);
        assertFalse(MCTSExecutor.worthPayment(pay, pass));
        pay.backpropagate(0.5);
        assertFalse(MCTSExecutor.worthPayment(pay, pass));
        pay.backpropagate(0.51);
        assertFalse(MCTSExecutor.worthPayment(pay, pass));
        pay.backpropagate(0.9);
        assertTrue(MCTSExecutor.worthPayment(pay, pass));
    }
}
