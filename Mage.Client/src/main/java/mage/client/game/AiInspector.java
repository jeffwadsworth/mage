package mage.client.game;

import mage.game.GameStates.Decision;
import mage.view.GameView.AiSeat;

import javax.swing.*;
import java.awt.*;
import java.util.List;
import java.util.Collections;
import java.util.UUID;
import java.util.function.Consumer;

/** Live snapshots received only for seats the server allows us to inspect. */
final class AiInspector extends JPanel {
    private final JComboBox<String> chooser = new JComboBox<>();
    private final JTextArea report = new JTextArea();
    private List<AiSeat> seats = Collections.emptyList();
    private String section = "Thinking";

    AiInspector(JPanel controls, Consumer<String> open) {
        super(new BorderLayout());
        report.setEditable(false);
        report.setLineWrap(true);
        report.setWrapStyleWord(true);
        report.setMargin(new Insets(12, 12, 12, 12));
        add(new JScrollPane(report));
        controls.add(new JLabel("Inspect AI"));
        controls.add(chooser);
        chooser.addActionListener(e -> refresh());
        for (String label : new String[]{"Hand", "Library", "Thinking"}) {
            JButton button = new JButton(label);
            button.setFocusable(false);
            button.addActionListener(e -> {
                section = label;
                refresh();
                open.accept(label);
            });
            controls.add(button);
        }
    }

    void updateSeats(List<AiSeat> next) {
        int index = chooser.getSelectedIndex();
        UUID selected = index < 0 ? null : seats.get(index).id;
        boolean rebuild = seats.size() != next.size();
        for (int i = 0; !rebuild && i < next.size(); i++) {
            rebuild = !seats.get(i).id.equals(next.get(i).id);
        }
        seats = next;
        if (rebuild) {
            chooser.removeAllItems();
            for (AiSeat seat : seats) {
                chooser.addItem(seat.name);
                if (seat.id.equals(selected)) {
                    chooser.setSelectedIndex(chooser.getItemCount() - 1);
                }
            }
        }
        refresh();
    }

    private void refresh() {
        int index = chooser.getSelectedIndex();
        if (index < 0) {
            report.setText("");
            return;
        }
        AiSeat seat = seats.get(index);
        StringBuilder text = new StringBuilder(seat.name).append("   /   ").append(section);
        if (section.equals("Thinking")) {
            Decision decision = seat.thinking;
            if (decision == null) {
                text.append("\n\nWaiting for a recorded decision.");
            } else {
                text.append("\n\n").append(decision.engine).append("   /   Turn ").append(decision.turn)
                        .append("\n").append(decision.step).append("   /   ").append(decision.action)
                        .append("\n\n").append(decision.details);
            }
        } else {
            boolean library = section.equals("Library");
            List<String> cards = library ? seat.library : seat.hand;
            text.append(" (").append(cards.size()).append(")");
            if (library) {
                text.append("\nTop to bottom");
            }
            text.append("\n");
            for (int i = 0; i < cards.size(); i++) {
                text.append("\n").append(i + 1).append(".  ").append(cards.get(i));
            }
        }
        if (!text.toString().equals(report.getText())) {
            report.setText(text.toString());
            report.setCaretPosition(0);
        }
    }
}
