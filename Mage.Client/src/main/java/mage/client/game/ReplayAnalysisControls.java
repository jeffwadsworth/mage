package mage.client.game;

import mage.game.GameStates.Decision;
import mage.view.GameView;

import javax.swing.*;
import java.util.List;
import java.util.UUID;
import java.util.function.IntConsumer;

/** One toolbar action per game panel, independent of replay initialization callbacks. */
final class ReplayAnalysisControls {
    private final JButton button = new JButton("Analysis");
    private final JSplitPane sidebar;
    private final JSplitPane chat;
    private final JTabbedPane tabs = new JTabbedPane();
    private ReplayAnalysisPanel panel;
    private final JPanel seatControls;
    private AiInspector inspector;

    ReplayAnalysisControls(JPanel toolbar, JPanel seatControls, JSplitPane sidebar, JSplitPane chat) {
        this.seatControls = seatControls;
        this.sidebar = sidebar;
        this.chat = chat;
        button.setVisible(false);
        button.addActionListener(e -> {
            if (panel != null) {
                tabs.setSelectedComponent(panel);
                int width = sidebar.getWidth();
                sidebar.setDividerLocation(Math.max(width / 2, width - 350));
            }
        });
        toolbar.add(button);
    }

    ReplayAnalysisPanel panel() {
        return panel;
    }

    void install(List<Decision> decisions, int size, UUID followedPlayer, IntConsumer seek) {
        // Repeated init callbacks must preserve the current filter and selection.
        if (panel != null || decisions == null || decisions.isEmpty()) {
            return;
        }
        panel = new ReplayAnalysisPanel(decisions, size, seek);
        if (followedPlayer != null) {
            panel.follow(followedPlayer);
        }
        tabs.addTab("AI analysis", panel);
        tabs.addTab("Chat & log", chat);
        sidebar.setRightComponent(tabs);
        button.setVisible(true);
    }

    void display(GameView view) {
        if (panel == null || view.getReplaySize() == 0) {
            return;
        }
        panel.display(view.getReplayFrame());
        if (inspector == null && !view.getAiSeats().isEmpty()) {
            inspector = new AiInspector(seatControls, label -> {
                tabs.setTitleAt(tabs.indexOfComponent(inspector), "AI " + label);
                tabs.setSelectedComponent(inspector);
                int width = sidebar.getWidth();
                sidebar.setDividerLocation(Math.max(width / 2, width - 370));
            });
            tabs.addTab("AI", inspector);
            seatControls.setVisible(true);
        }
        if (inspector != null) {
            inspector.updateSeats(view.getAiSeats());
        }
    }

    void reset() {
        if (panel != null) {
            button.setVisible(false);
            panel = null;
            if (inspector != null) {
                seatControls.setVisible(false);
                seatControls.removeAll();
                inspector = null;
            }
            tabs.removeAll();
            sidebar.setRightComponent(chat);
        }
    }
}
