package mage.client;

import mage.util.ThreadUtils;
import mage.util.XmageThreadFactory;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.concurrent.Semaphore;

/** Controls and history stay on the EDT. Only immutable text crosses from the game thread. */
final class ExhibitionDialog extends JPanel {
    static final XmageThreadFactory GAME_THREADS = new XmageThreadFactory(ThreadUtils.THREAD_PREFIX_GAME + " exhibition");
    private final SeatPanel first = new SeatPanel("A plays first", 0);
    private final SeatPanel second = new SeatPanel("B draws first", 1);
    final JButton start = new JButton("Start game");
    final JButton pause = new JButton("Pause");
    final JButton step = new JButton("Step");
    final JButton stop = new JButton("Stop");
    private final JCheckBox skip = new JCheckBox("Skip idle passes", true);
    private final JComboBox<String> speed = new JComboBox<>(new String[]{"Slow", "Normal", "Fast", "Instant"});
    private final JLabel status = new JLabel("Choose a preset or open a deck file for each seat.");
    private final JTextArea left = area();
    private final JTextArea right = area();
    private final JTextArea moves = area();
    private final JTextArea events = area();
    private final JTextArea stack = area();
    private final DefaultListModel<ExhibitionDuel.Frame> frames = new DefaultListModel<>();
    final JList<ExhibitionDuel.Frame> history = new JList<>(frames);
    private final Timer timer = new Timer(900, e -> advance());
    private ExhibitionDuel game;
    private Semaphore gate;
    private boolean paused;
    private boolean waiting;
    private boolean following;

    static void open(JFrame owner) {
        JDialog window = new JDialog(owner, "AI exhibition  /  Local duel", false);
        ExhibitionDialog panel = new ExhibitionDialog();
        window.setContentPane(panel);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                panel.cancel();
            }
        });
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        window.setSize(Math.min(1330, screen.width - 40), Math.min(850, screen.height - 80));
        window.setLocationRelativeTo(owner);
        window.setVisible(true);
    }

    ExhibitionDialog() {
        super(new BorderLayout(10, 10));
        setBorder(new EmptyBorder(12, 12, 12, 12));
        JPanel setup = new JPanel(new GridLayout(1, 2, 12, 0));
        setup.add(first);
        setup.add(second);
        JPanel header = new JPanel(new BorderLayout());
        header.add(setup, BorderLayout.NORTH);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        speed.setSelectedIndex(1);
        for (JComponent control : new JComponent[]{start, pause, step, stop, speed, skip}) {
            controls.add(control);
        }
        header.add(controls, BorderLayout.CENTER);
        header.add(status, BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        JPanel boards = new JPanel(new GridLayout(1, 2, 8, 0));
        boards.add(scroll(left, "A    /    [T] tapped"));
        boards.add(scroll(right, "B    /    [T] tapped"));
        JPanel table = new JPanel(new BorderLayout(0, 6));
        table.add(boards, BorderLayout.CENTER);
        stack.setRows(2);
        table.add(new JScrollPane(stack), BorderLayout.SOUTH);
        JPanel analysis = new JPanel(new GridLayout(2, 1, 0, 6));
        analysis.add(scroll(moves, "Top 5    /    MAD estimates or Monte Carlo sample means"));
        analysis.add(scroll(events, "Game log    /    Latest events through this decision"));
        JSplitPane board = split(JSplitPane.VERTICAL_SPLIT, table, analysis, 0.54);
        history.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        history.setFixedCellHeight(26);
        history.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && history.getSelectedValue() != null) {
                if (!following && game != null) {
                    pause(true);
                }
                display(history.getSelectedValue());
            }
        });
        add(split(JSplitPane.HORIZONTAL_SPLIT, board, scroll(history, "Decision history    /    Select to review"), 0.70));
        timer.setRepeats(false);
        start.addActionListener(e -> launch());
        pause.addActionListener(e -> pause(!paused));
        step.addActionListener(e -> {
            if (history.getSelectedIndex() + 1 < frames.size()) {
                pause(true);
                select(history.getSelectedIndex() + 1);
            } else if (waiting) {
                pause(true);
                advance();
            }
        });
        stop.addActionListener(e -> cancel());
        running(false);
    }

    private static JSplitPane split(int direction, Component a, Component b, double ratio) {
        JSplitPane pane = new JSplitPane(direction, a, b);
        pane.setResizeWeight(ratio);
        pane.setDividerLocation(ratio);
        a.setPreferredSize(new Dimension(0, 0));
        b.setPreferredSize(new Dimension(0, 0));
        return pane;
    }

    private static JScrollPane scroll(Component view, String label) {
        JScrollPane pane = new JScrollPane(view);
        pane.setBorder(BorderFactory.createTitledBorder(label));
        return pane;
    }

    private static JTextArea area() {
        JTextArea text = new JTextArea();
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setMargin(new Insets(8, 10, 8, 10));
        text.setBackground(new Color(23, 39, 52));
        text.setForeground(new Color(228, 240, 243));
        text.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        return text;
    }

    private void display(ExhibitionDuel.Frame frame) {
        status.setText(frame.title);
        left.setText(frame.boards[0]);
        right.setText(frame.boards[1]);
        moves.setText(frame.moves);
        stack.setText(frame.stack);
        for (JTextArea area : new JTextArea[]{left, right, moves, stack}) {
            area.setCaretPosition(0);
        }
        StringBuilder recent = new StringBuilder();
        for (int i = history.getSelectedIndex(); i >= 0 && recent.length() < 2500; i--) {
            recent.insert(0, frames.get(i).events);
        }
        events.setText(recent.toString());
        events.setCaretPosition(events.getDocument().getLength());
    }

    private void select(int index) {
        following = true;
        history.setSelectedIndex(index);
        history.ensureIndexIsVisible(index);
        following = false;
    }

    private void running(boolean active) {
        first.enableSetup(!active);
        second.enableSetup(!active);
        start.setEnabled(!active);
        pause.setEnabled(active);
        stop.setEnabled(active);
        step.setEnabled(active || !frames.isEmpty());
    }

    private void pause(boolean value) {
        paused = value;
        timer.stop();
        pause.setText(value ? "Resume" : "Pause");
        if (!paused && waiting) {
            select(frames.size() - 1);
            advance();
        }
    }

    private void advance() {
        if (waiting) {
            waiting = false;
            gate.release();
        }
    }

    private void cancel() {
        if (game != null) {
            game.stopWatching();
            timer.stop();
            gate.release();
            game = null;
            waiting = false;
            running(false);
            status.setText("Stopped. Select a decision to review it.");
        }
    }

    private void launch() {
        ExhibitionDuel.Seat a = first.read();
        ExhibitionDuel.Seat b = second.read();
        ExhibitionDuel session = prepare();
        Thread worker = GAME_THREADS.newThread(() -> {
            try {
                session.play(a, b);
                SwingUtilities.invokeLater(() -> finish(session, null));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> finish(session, ex));
            }
        });
        worker.start();
    }

    ExhibitionDuel prepare() {
        frames.clear();
        waiting = false;
        for (JTextArea area : new JTextArea[]{left, right, moves, events, stack}) {
            area.setText("");
        }
        running(true);
        pause(false);
        status.setText("Loading decks and drawing opening hands...");
        Semaphore signal = new Semaphore(0);
        gate = signal;
        game = new ExhibitionDuel(frame -> {
            SwingUtilities.invokeLater(() -> receive(signal, frame));
            signal.acquireUninterruptibly();
        });
        return game;
    }

    private void receive(Semaphore signal, ExhibitionDuel.Frame frame) {
        if (signal != gate || game == null) {
            signal.release();
            return;
        }
        boolean live = history.getSelectedIndex() == frames.size() - 1;
        frames.addElement(frame);
        if (live) {
            select(frames.size() - 1);
        }
        waiting = true;
        if (frame.title.startsWith("Game over")) {
            advance();
        } else if (!paused) {
            int delay = skip.isSelected() && frame.automatic ? 0 : new int[]{2200, 900, 250, 0}[speed.getSelectedIndex()];
            timer.setInitialDelay(delay);
            timer.restart();
        }
    }

    private void finish(ExhibitionDuel session, Exception error) {
        if (session == game) {
            timer.stop();
            waiting = false;
            game = null;
            running(false);
            if (error != null) {
                status.setText("Exhibition failed");
                JOptionPane.showMessageDialog(this, error.toString(), "Cannot play exhibition", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private static final class SeatPanel extends JPanel {
        final JComboBox<String> bot = new JComboBox<>(new String[]{"MAD", "Monte Carlo"});
        final JSpinner skill = new JSpinner(new SpinnerNumberModel(3, 1, 10, 1));
        final JComboBox<String> deck = new JComboBox<>(ExhibitionDuel.PRESETS);
        final JButton browse = new JButton("Open deck");

        SeatPanel(String title, int index) {
            super(new FlowLayout(FlowLayout.LEFT));
            setBorder(BorderFactory.createTitledBorder(title));
            bot.setSelectedIndex(index);
            deck.setSelectedIndex(index);
            deck.setPreferredSize(new Dimension(145, 26));
            add(bot);
            add(new JLabel("Skill"));
            add(skill);
            add(deck);
            add(browse);
            browse.addActionListener(e -> {
                JFileChooser chooser = new JFileChooser(new File("sample-decks"));
                if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                    String path = chooser.getSelectedFile().getAbsolutePath();
                    deck.addItem(path);
                    deck.setSelectedItem(path);
                    deck.setToolTipText(path);
                }
            });
        }

        void enableSetup(boolean enabled) {
            for (Component component : getComponents()) {
                component.setEnabled(enabled);
            }
        }

        ExhibitionDuel.Seat read() {
            return new ExhibitionDuel.Seat(bot.getSelectedIndex() == 0, (Integer) skill.getValue(),
                    (String) deck.getSelectedItem());
        }
    }
}
