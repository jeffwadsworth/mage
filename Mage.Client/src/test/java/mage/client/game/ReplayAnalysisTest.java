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
    private static GameStates recordedDecisions() {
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
        return states;
    }

    @Test
    public void repeatedReplayInitKeepsOneWorkingAnalysisButton() throws Exception {
        GameStates states = recordedDecisions();
        SwingUtilities.invokeAndWait(() -> {
            JPanel toolbar = new JPanel();
            JSplitPane sidebar = new JSplitPane();
            JSplitPane chat = new JSplitPane();
            sidebar.setRightComponent(chat);
            sidebar.setSize(1000, 600);
            ReplayAnalysisControls controls = new ReplayAnalysisControls(toolbar, new JPanel(), sidebar, chat);
            JButton button = find(toolbar, JButton.class);
            assertFalse(button.isVisible());
            for (int game = 0; game < 2; game++) {
                controls.install(new ArrayList<>(), 0, null, offset -> fail());
                assertFalse(button.isVisible());
                UUID followed = states.getDecisions().get(game).player;
                controls.install(states.getDecisions(), states.getSize(), followed, offset -> fail());
                ReplayAnalysisPanel current = controls.panel();
                controls.install(states.getDecisions(), states.getSize(), null, offset -> fail());
                controls.install(states.getDecisions(), states.getSize(), null, offset -> fail());
                assertEquals(followed, current.followedPlayer());
                assertSame(current, controls.panel());
                assertEquals(1, toolbar.getComponentCount());
                assertEquals(1, button.getActionListeners().length);
                assertTrue(button.isVisible());
                JTabbedPane tabs = (JTabbedPane) sidebar.getRightComponent();
                tabs.setSelectedComponent(chat);
                button.doClick(0);
                assertSame(current, tabs.getSelectedComponent());
                assertEquals(650, sidebar.getDividerLocation());
                controls.reset();
                assertFalse(button.isVisible());
                assertSame(chat, sidebar.getRightComponent());
                assertNull(controls.panel());
            }
        });
    }

    @Test
    public void filterAndSeekWithoutMovingBoardOnRefresh() throws Exception {
        GameStates states = recordedDecisions();
        UUID madId = states.getDecisions().get(0).player;
        SwingUtilities.invokeAndWait(() -> {
            List<Integer> offsets = new ArrayList<>();
            ReplayAnalysisPanel panel = new ReplayAnalysisPanel(states.getDecisions(), states.getSize(), offsets::add);
            JComboBox<?> seats = find(panel, JComboBox.class);
            JList<?> choices = find(panel, JList.class);
            JTextArea report = find(panel, JTextArea.class);
            assertEquals(3, seats.getItemCount());
            panel.display(2);
            assertTrue(report.getText().contains("River Boa"));
            panel.follow(madId);
            assertEquals(madId, panel.followedPlayer());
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
    public void replayInspectionSurvivesSeeksAndSharesTheAnalysisTabs() throws Exception {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        Player mad = new ComputerPlayer7("A", RangeOfInfluence.ALL, 3);
        Player mc = new ComputerPlayerMCTS("B", RangeOfInfluence.ALL, 3);
        game.addPlayer(mad, new Deck());
        game.addPlayer(mc, new Deck());
        TwoPlayerMatch match = new TwoPlayerMatch(new MatchOptions("Bots", "Two Player Duel", false));
        match.addPlayer(mad, new Deck());
        match.addPlayer(mc, new Deck());
        game.setSaveGame(true);
        GameStates states = game.getGameStates();
        states.enableAnalysis();
        states.record(game, mad.getId(), "MAD", "Attack", "42 pts");
        states.record(game, mc.getId(), "Monte Carlo", "Block", "120 simulations");
        GameView first = GameView.forReplay(game, 0, true);
        GameView second = GameView.forReplay(game, 1, false);
        SwingUtilities.invokeAndWait(() -> {
            JPanel toolbar = new JPanel();
            JPanel seats = new JPanel();
            JSplitPane sidebar = new JSplitPane();
            ReplayAnalysisControls controls = new ReplayAnalysisControls(toolbar, seats, sidebar, new JSplitPane());
            controls.install(first.getReplayDecisions(), first.getReplaySize(), null, offset -> fail());
            controls.display(first);
            JComboBox<?> chooser = find(seats, JComboBox.class);
            chooser.setSelectedItem("B");
            controls.display(second);
            JTabbedPane tabs = (JTabbedPane) sidebar.getRightComponent();
            List<String> buttons = new ArrayList<>();
            for (Component child : seats.getComponents()) {
                if (child instanceof JButton) {
                    JButton button = (JButton) child;
                    buttons.add(button.getText());
                    button.doClick(0);
                    assertTrue(tabs.getSelectedComponent() instanceof AiInspector);
                    assertTrue(find(tabs, AiInspector.class).isVisible());
                    assertTrue(find((Container) tabs.getSelectedComponent(), JTextArea.class)
                            .getText().contains("B   /   " + button.getText()));
                }
            }
            assertEquals(Arrays.asList("Hand", "Library", "Thinking"), buttons);
            JTextArea report = find((Container) tabs.getSelectedComponent(), JTextArea.class);
            assertTrue(report.getText().contains("120 simulations"));
            controls.display(first);
            assertFalse(report.getText().contains("120 simulations"));
            assertEquals("B", chooser.getSelectedItem());
            find(toolbar, JButton.class).doClick(0);
            assertSame(controls.panel(), tabs.getSelectedComponent());
            controls.reset();
            assertFalse(seats.isVisible());
            assertEquals(0, seats.getComponentCount());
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
