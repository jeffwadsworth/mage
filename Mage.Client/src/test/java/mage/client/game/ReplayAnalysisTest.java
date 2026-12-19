package mage.client.game;

import mage.cards.decks.Deck;
import mage.constants.MultiplayerAttackOption;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.game.GameStates;
import mage.game.TwoPlayerDuel;
import mage.game.TwoPlayerMatch;
import mage.game.match.MatchOptions;
import mage.game.mulligan.MulliganType;
import mage.player.ai.ComputerPlayer7;
import mage.player.ai.ComputerPlayerMCTS;
import mage.players.Player;
import mage.view.GameView;
import org.junit.Test;

import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.*;

public class ReplayAnalysisTest {
    @Test
    public void filterAndSeekWithoutMovingBoardOnRefresh() throws Exception {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        Player mad = new ComputerPlayer7("A", RangeOfInfluence.ALL, 3);
        Player mc = new ComputerPlayerMCTS("B", RangeOfInfluence.ALL, 3);
        game.addPlayer(mad, new Deck());
        game.addPlayer(mc, new Deck());
        game.setSaveGame(true);
        GameStates states = game.getGameStates();
        states.enableAnalysis();
        states.record(game, mad.getId(), "MAD", "Attack", "Selected attacker");
        game.saveState(false);
        states.record(game, mc.getId(), "Monte Carlo", "Block", "Block with River Boa");
        SwingUtilities.invokeAndWait(() -> {
            List<Integer> offsets = new ArrayList<>();
            ReplayAnalysisPanel panel = new ReplayAnalysisPanel(states.getDecisions(), states.getSize(), offsets::add);
            JComboBox<?> seats = find(panel, JComboBox.class);
            JList<?> choices = find(panel, JList.class);
            JTextArea report = find(panel, JTextArea.class);
            assertEquals(3, seats.getItemCount());
            panel.display(2);
            assertTrue(report.getText().contains("River Boa"));
            panel.follow(mad.getId());
            assertEquals(mad.getId(), panel.followedPlayer());
            assertEquals(1, choices.getModel().getSize());
            assertTrue(report.getText().contains("Selected attacker"));
            seats.setSelectedIndex(0);
            assertTrue(offsets.isEmpty());
            choices.setSelectedIndex(0);
            panel.display(0);
            find(panel, JTextField.class).setText("river boa");
            assertEquals(1, choices.getModel().getSize());
            choices.setSelectedIndex(0);
            assertEquals(Arrays.asList(-2, 2), offsets);
        });
    }

    @Test
    public void liveButtonsFollowSelectedBotAcrossUpdates() throws Exception {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        Player mad = new ComputerPlayer7("A", RangeOfInfluence.ALL, 3);
        Player mc = new ComputerPlayerMCTS("B", RangeOfInfluence.ALL, 3);
        game.addPlayer(mad, new Deck());
        game.addPlayer(mc, new Deck());
        TwoPlayerMatch match = new TwoPlayerMatch(new MatchOptions("Bots", "Two Player Duel", false));
        match.addPlayer(mad, new Deck());
        match.addPlayer(mc, new Deck());
        GameStates states = game.getGameStates();
        states.enableLiveAnalysis(null);
        states.record(game, mad.getId(), "MAD", "Attack", "1. Selected   42 pts");
        GameView first = new GameView(game.getState(), game, null, UUID.randomUUID());
        states.record(game, mc.getId(), "Monte Carlo", "Block", "120 simulations");
        GameView second = new GameView(game.getState(), game, null, UUID.randomUUID());
        SwingUtilities.invokeAndWait(() -> {
            JPanel controls = new JPanel();
            List<String> opened = new ArrayList<>();
            AiInspector panel = new AiInspector(controls, opened::add);
            panel.updateSeats(first.getAiSeats());
            JComboBox<?> seats = find(controls, JComboBox.class);
            seats.setSelectedItem("A");
            JTextArea report = find(panel, JTextArea.class);
            for (Component control : controls.getComponents()) {
                if (control instanceof JButton) {
                    JButton button = (JButton) control;
                    button.doClick(0);
                    assertTrue(report.getText().contains(button.getText()));
                }
            }
            assertEquals(Arrays.asList("Hand", "Library", "Thinking"), opened);
            assertTrue(report.getText().contains("42 pts"));
            seats.setSelectedItem("B");
            assertFalse(report.getText().contains("42 pts"));
            panel.updateSeats(second.getAiSeats());
            assertTrue(report.getText().contains("120 simulations"));
        });
    }

    private static <T> T find(Container parent, Class<T> type) {
        for (Component child : parent.getComponents()) {
            if (type.isInstance(child)) {
                return type.cast(child);
            }
            if (child instanceof Container) {
                T found = find((Container) child, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    public void sequenceOwnsSnapshotOfSelectedGames() {
        List<UUID> ids = new ArrayList<>(Arrays.asList(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
        List<UUID> expected = new ArrayList<>(ids);
        List<UUID> opened = new ArrayList<>();
        ReplaySequence sequence = new ReplaySequence(ids, opened::add);
        ids.clear();
        assertTrue(sequence.hasNext());
        assertEquals("Game 1 of 3", sequence.label());
        sequence.open(true);
        assertSame(sequence, ReplaySequence.take(expected.get(0)));
        assertNull(ReplaySequence.take(expected.get(0)));
        sequence.advance(false);
        assertFalse(ReplaySequence.take(expected.get(1)).autoplay);
        sequence.advance(true);
        assertTrue(ReplaySequence.take(expected.get(2)).autoplay);
        assertFalse(sequence.hasNext());
        sequence.advance(true);
        assertEquals(expected, opened);
    }
}
