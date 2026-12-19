package mage.client.game;

import mage.game.GameStates.Decision;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntConsumer;

/** Read-only index over the original search results, never a new search. */
final class ReplayAnalysisPanel extends JPanel {
    private final JComboBox<String> seats = new JComboBox<>();
    private final List<UUID> players = new ArrayList<>();
    private final JTextField query = new JTextField();
    private final DefaultListModel<Decision> visible = new DefaultListModel<>();
    private final JList<Decision> choices = new JList<>(visible);
    private final JTextArea report = new JTextArea();
    private final JLabel status = new JLabel();
    private final JButton previous = new JButton("Previous");
    private final JButton jump = new JButton("Jump");
    private final JButton next = new JButton("Next");
    private final List<Decision> decisions;
    private final int size;
    private int frame;
    private boolean syncing;

    ReplayAnalysisPanel(List<Decision> decisions, int size, IntConsumer seek) {
        super(new BorderLayout(0, 6));
        this.decisions = decisions;
        this.size = size;
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        setMinimumSize(new Dimension(140, 100));
        JPanel filters = new JPanel(new GridLayout(0, 1, 0, 4));
        seats.addItem("All AI players");
        for (Decision decision : decisions) {
            if (!players.contains(decision.player)) {
                players.add(decision.player);
                seats.addItem(players.size() + "   " + decision.name + " / " + decision.engine);
            }
        }
        seats.setToolTipText("Follow one AI or review both sides");
        filters.add(seats);
        JPanel search = new JPanel(new BorderLayout(5, 0));
        search.add(new JLabel("Find"), BorderLayout.WEST);
        query.setToolTipText("Filter by card, player, step or decision");
        search.add(query);
        filters.add(search);
        filters.add(status);
        add(filters, BorderLayout.NORTH);

        choices.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        choices.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                           boolean selected, boolean focus) {
                Decision d = (Decision) value;
                String title = "T" + d.turn + "   " + d.name + "   /   " + summary(d);
                JLabel cell = (JLabel) super.getListCellRendererComponent(list, title, index, selected, focus);
                cell.setBorder(BorderFactory.createEmptyBorder(5, 4, 5, 4));
                cell.setToolTipText(title + "   /   " + d.step + "   /   " + d.action);
                return cell;
            }
        });
        report.setEditable(false);
        report.setLineWrap(true);
        report.setWrapStyleWord(true);
        report.setMargin(new Insets(7, 7, 7, 7));
        report.setFont(UIManager.getFont("Label.font").deriveFont(Font.PLAIN));
        JPanel controls = new JPanel(new GridLayout(1, 3, 3, 0));
        for (JButton button : new JButton[]{previous, jump, next}) {
            button.setMargin(new Insets(4, 2, 4, 2));
            controls.add(button);
        }
        previous.addActionListener(e -> choices.setSelectedIndex(choices.getSelectedIndex() - 1));
        next.addActionListener(e -> choices.setSelectedIndex(choices.getSelectedIndex() + 1));
        jump.addActionListener(e -> {
            if (choices.getSelectedValue() != null) {
                seek.accept(choices.getSelectedValue().frame - frame);
            }
        });
        jump.setToolTipText("Jump back to the displayed decision");
        query.addActionListener(e -> next.doClick());
        add(controls, BorderLayout.SOUTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                new JScrollPane(choices), new JScrollPane(report));
        split.setResizeWeight(0.38);
        split.setDividerLocation(175);
        add(split);
        choices.addListSelectionListener(e -> {
            Decision selected = choices.getSelectedValue();
            if (!syncing && !e.getValueIsAdjusting() && selected != null) {
                seek.accept(selected.frame - frame);
            }
        });
        seats.addActionListener(e -> filter());
        query.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
            public void changedUpdate(DocumentEvent e) { filter(); }
        });
        filter();
    }

    private static String summary(Decision d) {
        String first = d.details.split("\\n", 2)[0];
        for (String row : d.details.split("\n")) {
            if (row.matches("[1-5]\\. Selected   .*")) {
                first = row.substring(3);
                break;
            }
        }
        if (first.startsWith("Selected   ")) {
            String[] parts = first.split("   ");
            return parts[parts.length - 1];
        }
        return first.startsWith("chose: ") ? first.substring(7) : first;
    }

    UUID followedPlayer() {
        int seat = seats.getSelectedIndex() - 1;
        return seat < 0 ? null : players.get(seat);
    }

    void follow(UUID player) {
        seats.setSelectedIndex(players.indexOf(player) + 1);
    }

    private void filter() {
        syncing = true;
        visible.clear();
        int seat = seats.getSelectedIndex() - 1;
        String term = query.getText().trim().toLowerCase(Locale.ROOT);
        for (Decision d : decisions) {
            if ((seat < 0 || players.get(seat).equals(d.player)) && (term.isEmpty()
                    || (d.name + " " + d.step + " " + d.action + " " + d.details).toLowerCase(Locale.ROOT).contains(term))) {
                visible.addElement(d);
            }
        }
        display(frame);
    }

    void display(int frame) {
        this.frame = frame;
        syncing = true;
        int index = visible.size() - 1;
        while (index >= 0 && visible.get(index).frame > frame) {
            index--;
        }
        status.setText("Frame " + (frame + 1) + " / " + size + "    \u00b7    " + visible.size() + " decisions");
        previous.setEnabled(index > 0);
        next.setEnabled(index + 1 < visible.size());
        jump.setEnabled(index >= 0 && visible.get(index).frame != frame);
        if (index < 0) {
            choices.clearSelection();
            if (!visible.isEmpty()) {
                choices.ensureIndexIsVisible(0);
            }
            report.setText(visible.isEmpty() ? "No matching decisions." :
                    "Select a decision to jump to the board before that play. Use Play to follow the recording.");
        } else {
            choices.setSelectedIndex(index);
            choices.ensureIndexIsVisible(index);
            Decision d = visible.get(index);
            String guide = "MAD".equals(d.engine)
                    ? "Points compare the evaluated positions. Higher is better for this AI."
                    : "Mean is the average simulation score. Visits count simulations. Delta compares matched trials against the reference. The largest mean need not win.";
            String details = d.details.replace("chose: ", "Selected   ")
                    .replace("\n  review: ", "\n\nReview   ")
                    .replaceAll("\\n  ([1-5])\\. mean=", "\n\n$1. Mean ");
            report.setText((frame == d.frame ? "Current decision" : "Last matching decision")
                    + "   \u00b7   Frame " + (d.frame + 1) + "\n" + d.name + " / " + d.engine
                    + "\nTurn " + d.turn + "   \u00b7   " + d.step + "   \u00b7   " + d.action
                    + "\n\n" + details + "\n\n" + guide);
        }
        report.setCaretPosition(0);
        syncing = false;
    }
}
