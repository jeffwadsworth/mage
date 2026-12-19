package mage.client.game;

import mage.constants.PlayerAction;
import mage.view.DuelView;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

import static mage.constants.PlayerAction.*;

/** Live spectator display. Neither the score nor the history feeds back into play. */
final class DuelDashboard extends JPanel {
    private static final Color INK = new Color(0x0e1726);
    private static final Color LEFT = new Color(0x52e2ce);
    private static final Color RIGHT = new Color(0xffad60);
    private static final Color MUTED = new Color(0xadc0d7);
    private static final Color TRACK = new Color(0x304359);
    private final JButton pause = new JButton("Pause");
    private final JButton step = new JButton("Step");
    private final JComboBox<String> mode = new JComboBox<>(new String[]{"Dial", "Balance", "Trend"});
    private final Meter meter = new Meter();
    private final Map<Integer, Double> turns = new LinkedHashMap<>();
    private DuelView view;
    private int turn;

    DuelDashboard(Consumer<PlayerAction> send) {
        super(new BorderLayout());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.CENTER, 5, 5));
        controls.setBackground(INK);
        for (JButton button : new JButton[]{pause, step}) {
            button.setUI(new javax.swing.plaf.basic.BasicButtonUI());
            button.setOpaque(true);
            button.setBackground(TRACK);
            button.setForeground(Color.WHITE);
            button.setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 12));
        }
        controls.add(pause);
        controls.add(step);
        controls.add(mode);
        pause.addActionListener(e -> send.accept(view.paused ? RESUME_AI_DUEL : PAUSE_AI_DUEL));
        pause.setToolTipText("Pause at the next server update or resume the duel");
        step.addActionListener(e -> send.accept(STEP_AI_DUEL));
        step.setToolTipText("Advance one server update and pause again");
        mode.getAccessibleContext().setAccessibleName("Advantage meter");
        mode.addActionListener(e -> meter.repaint());
        meter.setPreferredSize(new Dimension(320, 200));
        meter.setToolTipText("AI evaluation of life, cards in hand and permanents. Trend shows up to 24 turns.");
        add(meter, BorderLayout.CENTER);
        add(controls, BorderLayout.SOUTH);
        setVisible(false);
    }

    static double advantage(DuelView duel) {
        double total = Math.abs((double) duel.leftScore) + Math.abs((double) duel.rightScore);
        return total == 0 ? 0 : (duel.leftScore - (double) duel.rightScore) / total;
    }

    void display(DuelView next, int currentTurn, boolean owner) {
        if (next == null) {
            return;
        }
        view = next;
        turn = currentTurn;
        if (!view.finished) {
            turns.put(turn, advantage(view));
            if (turns.size() > 24) {
                turns.remove(turns.keySet().iterator().next());
            }
        }
        pause.setVisible(owner && !view.finished);
        step.setVisible(owner && !view.finished);
        pause.setText(view.paused ? "Resume" : "Pause");
        pause.setBackground(view.paused ? RIGHT : LEFT);
        pause.setForeground(INK);
        step.setEnabled(view.paused);
        meter.getAccessibleContext().setAccessibleName(view.left + " " + result(true) + ", "
                + view.right + " " + result(false) + ", " + status() + ", " + lead());
        setVisible(true);
        repaint();
    }

    private String status() {
        return view.finished ? "FINAL" : view.paused ? "PAUSED" : "LIVE";
    }

    private String result(boolean left) {
        if (view.finished) {
            if (view.winner == 0) {
                return "DRAW";
            }
            return left == (view.winner > 0) ? "WIN" : "LOSS";
        }
        return String.format("%,d", left ? view.leftScore : view.rightScore);
    }

    private String lead() {
        long gap = Math.abs((long) view.leftScore - view.rightScore);
        if (view.finished) {
            return view.winner == 0 ? "Draw" : (view.winner > 0 ? view.left : view.right) + " wins";
        }
        return gap == 0 ? "Even position" : (view.leftScore > view.rightScore ? view.left : view.right)
                + "  +" + String.format("%,d", gap) + (gap == 1 ? " pt" : " pts");
    }

    private static void text(Graphics2D g, String s, int x, int y, int size, Color color, int width) {
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, size));
        g.setColor(color);
        FontMetrics fm = g.getFontMetrics();
        if (fm.stringWidth(s) > width) {
            while (s.length() > 1 && fm.stringWidth(s + "...") > width) {
                s = s.substring(0, s.length() - 1);
            }
            s += "...";
        }
        g.drawString(s, x - fm.stringWidth(s) / 2, y);
    }

    private final class Meter extends JPanel {
        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                g.setColor(INK);
                g.fillRect(0, 0, getWidth(), getHeight());
                if (view == null) {
                    return;
                }
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                double scale = Math.min(getWidth() / 320.0, getHeight() / 200.0);
                g.translate((getWidth() - 320 * scale) / 2, (getHeight() - 200 * scale) / 2);
                g.scale(scale, scale);
                double value = view.finished ? view.winner : advantage(view);
                Color accent = value == 0 ? Color.WHITE : value > 0 ? LEFT : RIGHT;
                g.setPaint(new RadialGradientPaint(160, 117, 135, new float[]{0, 1},
                        new Color[]{new Color(0x233952), INK}));
                g.fillRect(0, 0, 320, 200);
                text(g, "BOARD ADVANTAGE", 74, 19, 11, MUTED, 140);
                text(g, status() + "   /   T" + turn, 258, 19, 11, view.paused ? RIGHT : Color.WHITE, 112);
                switch (mode.getSelectedIndex()) {
                    case 1: balance(g, value); break;
                    case 2: trend(g); break;
                    default: dial(g, value, accent);
                }
                text(g, lead(), 160, 143, 16, accent, 302);
                g.setColor(TRACK);
                g.drawLine(16, 153, 304, 153);
                g.drawLine(160, 163, 160, 192);
                text(g, view.left, 80, 172, 12, LEFT, 144);
                text(g, view.right, 240, 172, 12, RIGHT, 144);
                text(g, result(true), 80, 194, 20, Color.WHITE, 144);
                text(g, result(false), 240, 194, 20, Color.WHITE, 144);
            } finally {
                g.dispose();
            }
        }

        private void dial(Graphics2D g, double value, Color accent) {
            g.setStroke(new BasicStroke(10, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setPaint(new GradientPaint(82, 0, LEFT, 157, 0, new Color(0x6a809b)));
            g.drawArc(84, 39, 152, 152, 95, 85);
            g.setPaint(new GradientPaint(163, 0, new Color(0x6a809b), 238, 0, RIGHT));
            g.drawArc(84, 39, 152, 152, 0, 85);
            g.translate(160, 115);
            for (int i = -10; i <= 10; i++) {
                double angle = i * Math.PI / 20;
                g.rotate(angle);
                g.setStroke(new BasicStroke(i % 5 == 0 ? 2 : 1));
                g.setColor(i % 5 == 0 ? Color.WHITE : MUTED);
                g.drawLine(0, -65, 0, i % 5 == 0 ? -55 : -61);
                g.rotate(-angle);
            }
            double angle = -value * Math.PI / 2;
            g.rotate(angle);
            g.setColor(Color.WHITE);
            g.fillPolygon(new int[]{-4, 0, 4}, new int[]{0, -69, 0}, 3);
            g.setColor(INK);
            g.fillOval(-9, -9, 18, 18);
            g.setColor(accent);
            g.fillOval(-5, -5, 10, 10);
            g.rotate(-angle);
            g.translate(-160, -115);
        }

        private void balance(Graphics2D g, double value) {
            int split = 160 + (int) Math.round(136 * value);
            Shape bar = new RoundRectangle2D.Double(24, 65, 272, 24, 18, 18);
            Shape old = g.getClip();
            g.clip(bar);
            g.setColor(LEFT);
            g.fillRect(24, 65, split - 24, 24);
            g.setColor(RIGHT);
            g.fillRect(split, 65, 296 - split, 24);
            g.setClip(old);
            g.setColor(Color.WHITE);
            g.drawLine(160, 57, 160, 97);
            text(g, "EVEN", 160, 112, 10, MUTED, 80);
        }

        private void trend(Graphics2D g) {
            if (turns.isEmpty()) {
                return;
            }
            g.setColor(TRACK);
            for (int y = 36; y <= 108; y += 36) {
                g.drawLine(24, y, 296, y);
            }
            text(g, "T" + turns.keySet().iterator().next(), 36, 122, 10, MUTED, 64);
            text(g, "T" + turn, 284, 122, 10, MUTED, 64);
            g.setColor(MUTED);
            g.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{3, 5}, 0));
            g.drawLine(24, 72, 296, 72);
            int index = 0;
            int previousX = 24;
            int previousY = 72;
            g.setStroke(new BasicStroke(2));
            for (double point : turns.values()) {
                int x = turns.size() == 1 ? 296 : 24 + 272 * index / (turns.size() - 1);
                int y = 72 - (int) Math.round(36 * point);
                g.setColor(point > 0 ? LEFT : point < 0 ? RIGHT : Color.WHITE);
                if (index++ > 0) {
                    g.drawLine(previousX, previousY, x, y);
                }
                g.fillOval(x - 3, y - 3, 6, 6);
                previousX = x;
                previousY = y;
            }
        }
    }
}
