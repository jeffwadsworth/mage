package mage.client;

import mage.client.ExhibitionBoard.Zone;
import mage.client.ExhibitionPosition.Side;
import mage.view.CardView;
import mage.player.ai.StrategicPlan;
import mage.util.ThreadUtils;
import mage.util.XmageThreadFactory;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.concurrent.Semaphore;

/** Controls and history stay on the EDT. The game thread publishes detached position snapshots. */
final class ExhibitionDialog extends JPanel {
    static final XmageThreadFactory GAME_THREADS = new XmageThreadFactory(ThreadUtils.THREAD_PREFIX_GAME + " exhibition");
    private final SeatPanel first = new SeatPanel("A plays first", 0);
    private final SeatPanel second = new SeatPanel("B draws first", 1);
    final JButton start = new JButton("Start game");
    final JButton pause = new JButton("Pause");
    final JButton back = new JButton("Back");
    final JButton replay = new JButton("Replay");
    final JButton latest = new JButton("Latest");
    final ExhibitionBoard board = new ExhibitionBoard();
    final JTabbedPane views = new JTabbedPane();
    final ZoneInspector zones = new ZoneInspector();
    private final JTextArea[] options = new JTextArea[5];
    private final JLabel caption = new JLabel("  Top 5   /   Hover a move to preview");
    private final Timer playback = new Timer(900, e -> replayNext());
    final JButton step = new JButton("Step");
    final JButton stop = new JButton("Stop");
    private final JCheckBox sounds = new JCheckBox("Sound");
    private final JCheckBox skip = new JCheckBox("Skip idle passes", true);
    private final JComboBox<String> speed = new JComboBox<>(new String[]{"Slow", "Normal", "Fast", "Instant"});
    final JButton saveReplay = new JButton("Save replay...");
    final JButton loadReplay = new JButton("Load replay...");
    private boolean busy;
    private File replayFolder;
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
        JFrame window = new JFrame("AI exhibition  /  Local duel", owner.getGraphicsConfiguration());
        window.setIconImages(owner.getIconImages());
        WindowAdapter closeWithClient = new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                window.dispose();
            }
        };
        owner.addWindowListener(closeWithClient);
        ExhibitionDialog panel = new ExhibitionDialog();
        window.setContentPane(panel);
        window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        window.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                owner.removeWindowListener(closeWithClient);
                panel.cancel();
            }
        });
        GraphicsConfiguration config = owner.getGraphicsConfiguration();
        Insets insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
        Dimension screen = config.getBounds().getSize();
        screen.width -= insets.left + insets.right;
        screen.height -= insets.top + insets.bottom;
        window.setMinimumSize(new Dimension(Math.min(1050, screen.width - 40), Math.min(640, screen.height - 12)));
        window.setSize(Math.min(1600, screen.width - 40), Math.min(1050, screen.height - 12));
        window.setLocationRelativeTo(owner);
        window.setVisible(true);
    }

    ExhibitionDialog() {
        super(new BorderLayout(10, 10));
        setBorder(new EmptyBorder(12, 12, 12, 12));
        back.setToolTipText("Review the previous decision");
        step.setToolTipText("Advance one decision, including passes");
        replay.setToolTipText("Play recorded decisions from here, or restart from the last entry");
        latest.setToolTipText("Jump to the latest recorded decision");
        sounds.setToolTipText("Play XMage attack, block and stack sounds during forward play");
        JPanel setup = new JPanel(new GridLayout(1, 2, 12, 0));
        setup.add(first);
        setup.add(second);
        JPanel header = new JPanel(new BorderLayout());
        header.add(setup, BorderLayout.NORTH);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        speed.setSelectedIndex(1);
        for (JComponent control : new JComponent[]{start, pause, back, step, replay, latest, stop, speed, skip, sounds}) {
            controls.add(control);
        }
        header.add(controls, BorderLayout.CENTER);
        JPanel recording = new JPanel(new BorderLayout());
        JPanel files = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        files.add(saveReplay);
        files.add(loadReplay);
        saveReplay.setToolTipText("Save all decisions so far, including hidden cards and the current bookmark");
        loadReplay.setToolTipText("Stop or finish the current game before opening a recording");
        saveReplay.addActionListener(e -> chooseReplay(true));
        loadReplay.addActionListener(e -> chooseReplay(false));
        recording.add(status, BorderLayout.CENTER);
        recording.add(files, BorderLayout.EAST);
        header.add(recording, BorderLayout.SOUTH);
        add(header, BorderLayout.NORTH);

        JPanel boards = new JPanel(new GridLayout(1, 2, 8, 0));
        boards.add(scroll(left, "A    /    [T] tapped"));
        boards.add(scroll(right, "B    /    [T] tapped"));
        JPanel table = new JPanel(new BorderLayout(0, 6));
        table.add(boards, BorderLayout.CENTER);
        stack.setRows(2);
        table.add(new JScrollPane(stack), BorderLayout.SOUTH);
        table.add(scroll(moves, "Top five moves"), BorderLayout.NORTH);
        moves.setRows(6);
        views.addTab("Battlefield", board);
        views.setToolTipTextAt(0, "Hover a card to enlarge it. Select a zone under either life total to inspect its cards.");
        board.setMinimumSize(new Dimension(480, 370));
        views.addTab("Zones", zones);
        views.addTab("Text view", table);
        for (int seat = 0; seat < board.zones.length; seat++) {
            final int index = seat;
            for (Zone zone : Zone.values()) {
                board.zones[index][zone.ordinal()].addActionListener(e -> {
                    zones.select(index, zone);
                    views.setSelectedComponent(zones);
                });
            }
        }
        views.addChangeListener(e -> {
            if (views.getSelectedComponent() == zones) {
                stopReplay();
                if (game != null) {
                    pause(true);
                }
                zones.refresh();
            }
        });
        JPanel analysis = new JPanel(new BorderLayout(0, 4));
        JPanel rows = new JPanel(new GridLayout(5, 1, 0, 2));
        for (int i = 0; i < options.length; i++) {
            int index = i;
            JTextArea option = area();
            option.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
            option.setMargin(new Insets(3, 7, 3, 7));
            option.setRows(2);
            option.setColumns(25);
            option.setBackground(new Color(i == 0 ? 0x15564E : 0x1B303F));
            option.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    preview(index);
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    preview(-1);
                }
            });
            options[i] = option;
            rows.add(option);
        }
        analysis.add(caption, BorderLayout.NORTH);
        analysis.add(rows, BorderLayout.CENTER);
        JTabbedPane review = new JTabbedPane();
        review.addTab("Decisions", new JScrollPane(history));
        review.addTab("Game log", new JScrollPane(events));
        JPanel sidebar = new JPanel(new BorderLayout(0, 8));
        sidebar.add(analysis, BorderLayout.NORTH);
        sidebar.add(review, BorderLayout.CENTER);
        JLabel legend = new JLabel("<html><b style='color:#bc4837'>Attack</b> &nbsp; "
                + "<b style='color:#336fc1'>Block</b> &nbsp; <b style='color:#98489b'>Target</b>"
                + " &nbsp; <b style='color:#227762'>Attached</b> &nbsp; <b style='color:#ad7500'>Preview</b></html>");
        legend.setOpaque(true);
        legend.setBackground(new Color(0xEFF4F6));
        legend.setBorder(new EmptyBorder(4, 6, 4, 6));
        sidebar.add(legend, BorderLayout.SOUTH);
        history.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        history.setFixedCellHeight(26);
        history.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && history.getSelectedValue() != null) {
                if (!following) {
                    stopReplay();
                    if (game != null) {
                        pause(true);
                    }
                }
                display(history.getSelectedValue());
            }
        });
        add(split(JSplitPane.HORIZONTAL_SPLIT, views, sidebar, 0.69));
        playback.setRepeats(false);
        back.addActionListener(e -> {
            stopReplay();
            if (game != null) {
                pause(true);
            }
            select(Math.max(0, history.getSelectedIndex() - 1));
        });
        latest.addActionListener(e -> {
            stopReplay();
            select(frames.size() - 1);
        });
        replay.addActionListener(e -> {
            if (playback.isRunning()) {
                stopReplay();
            } else {
                if (game != null) {
                    pause(true);
                }
                if (history.getSelectedIndex() == frames.size() - 1) {
                    select(0);
                }
                replay.setText("Pause replay");
                schedule(playback, history.getSelectedValue());
            }
        });
        timer.setRepeats(false);
        start.addActionListener(e -> launch());
        pause.addActionListener(e -> {
            stopReplay();
            pause(!paused);
        });
        step.addActionListener(e -> {
            stopReplay();
            if (history.getSelectedIndex() + 1 < frames.size()) {
                if (game != null) {
                    pause(true);
                }
                select(history.getSelectedIndex() + 1);
            } else if (waiting) {
                pause(true);
                advance();
            }
        });
        stop.addActionListener(e -> cancel());
        running(false);
    }

    ExhibitionReplay recording() {
        return new ExhibitionReplay(java.util.Collections.list(frames.elements()), history.getSelectedIndex());
    }

    void openReplay(ExhibitionReplay recording) {
        stopReplay();
        frames.clear();
        recording.frames.forEach(frames::addElement);
        select(recording.selected);
    }

    private void chooseReplay(boolean saving) {
        stopReplay();
        if (game != null) {
            pause(true);
        }
        JFileChooser chooser = new JFileChooser(replayFolder);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter(
                "XMage exhibition (*.xmage-replay)", "xmage-replay"));
        chooser.setDialogTitle(saving ? "Save replay including hidden cards" : "Load exhibition replay");
        if (saving) {
            chooser.setSelectedFile(new File("Exhibition.xmage-replay"));
        }
        int result = saving ? chooser.showSaveDialog(this) : chooser.showOpenDialog(this);
        if (result != JFileChooser.APPROVE_OPTION) {
            return;
        }
        replayFolder = chooser.getCurrentDirectory();
        File file = chooser.getSelectedFile();
        if (saving && !file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".xmage-replay") && !file.isDirectory()) {
            file = new File(file.getPath() + ".xmage-replay");
        }
        if (saving && file.exists() && JOptionPane.showConfirmDialog(this,
                "Replace " + file.getName() + "?", "Save replay", JOptionPane.YES_NO_OPTION)
                != JOptionPane.YES_OPTION) {
            return;
        }
        transfer(file, saving);
    }

    void transfer(File file, boolean saving) {
        ExhibitionReplay snapshot = saving ? recording() : null;
        busy = true;
        start.setEnabled(false);
        navigation();
        JButton button = saving ? saveReplay : loadReplay;
        String label = button.getText();
        button.setText(saving ? "Saving..." : "Loading...");
        new SwingWorker<ExhibitionReplay, Void>() {
            @Override
            protected ExhibitionReplay doInBackground() throws Exception {
                if (saving) {
                    snapshot.save(file.toPath());
                    return null;
                }
                return ExhibitionReplay.load(file.toPath());
            }

            @Override
            protected void done() {
                try {
                    ExhibitionReplay loaded = get();
                    if (loaded != null) {
                        openReplay(loaded);
                    } else {
                        status.setText("Saved " + snapshot.frames.size() + " decisions to " + file.getName());
                    }
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    JOptionPane.showMessageDialog(ExhibitionDialog.this, cause.getMessage(),
                            saving ? "Cannot save replay" : "Cannot load replay", JOptionPane.ERROR_MESSAGE);
                } finally {
                    busy = false;
                    button.setText(label);
                    start.setEnabled(game == null);
                    navigation();
                }
            }
        }.execute();
    }

    private void schedule(Timer clock, ExhibitionDuel.Frame frame) {
        int delay = skip.isSelected() && frame.automatic ? 0 : new int[]{2200, 900, 250, 0}[speed.getSelectedIndex()];
        clock.setInitialDelay(delay);
        clock.restart();
    }

    private void stopReplay() {
        playback.stop();
        replay.setText("Replay");
    }

    void replayNext() {
        int next = history.getSelectedIndex() + 1;
        if (next < frames.size()) {
            select(next);
        }
        if (next + 1 < frames.size()) {
            schedule(playback, history.getSelectedValue());
        } else {
            stopReplay();
        }
    }

    void preview(int index) {
        ExhibitionDuel.Frame frame = history.getSelectedValue();
        if (frame == null) {
            return;
        }
        boolean show = index >= 0 && index < frame.previews.size() && frame.before != null;
        if (show) {
            stopReplay();
            if (game != null) {
                pause(true);
            }
            caption.setText("  Preview " + (index + 1) + "   /   Position before move");
            board.showPosition(frame.before, frame.previews.get(index));
        } else {
            caption.setText("  Top 5   /   Hover a move to preview");
            board.showPosition(frame.after, null);
        }
        if (views.getSelectedComponent() == zones) {
            zones.refresh();
        }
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
        preview(-1);
        String[] lines = frame.moves.split("\n");
        for (int i = 0; i < options.length; i++) {
            String line = i < lines.length ? lines[i].trim() : "";
            options[i].setText(line);
            options[i].setCaretPosition(0);
            options[i].setToolTipText(line.isEmpty() ? null : line);
        }
        navigation();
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
        int previous = history.getSelectedIndex();
        following = true;
        history.setSelectedIndex(index);
        history.ensureIndexIsVisible(index);
        following = false;
        if (previous >= 0 && index == previous + 1 && speed.getSelectedIndex() != 3) {
            board.transition(frames.get(previous).after, frames.get(index).after, sounds.isSelected());
        }
    }

    private void navigation() {
        int i = history.getSelectedIndex();
        saveReplay.setEnabled(!busy && i >= 0);
        loadReplay.setEnabled(!busy && game == null && start.isEnabled());
        back.setEnabled(i > 0);
        latest.setEnabled(i >= 0 && i < frames.size() - 1);
        replay.setEnabled(frames.size() > 1);
        step.setEnabled(latest.isEnabled() || waiting);
    }

    private void running(boolean active) {
        first.enableSetup(!active);
        second.enableSetup(!active);
        start.setEnabled(!active && !busy);
        pause.setEnabled(active);
        stop.setEnabled(active);
        navigation();
    }

    private void pause(boolean value) {
        paused = value;
        timer.stop();
        pause.setText(value ? "Resume" : "Pause");
        if (!paused && !frames.isEmpty()) {
            select(frames.size() - 1);
            advance();
        }
    }

    private void advance() {
        if (waiting) {
            waiting = false;
            navigation();
            gate.release();
        }
    }

    private void cancel() {
        stopReplay();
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
        stopReplay();
        frames.clear();
        board.showPosition(null, null);
        views.setSelectedComponent(board);
        zones.refresh();
        caption.setText("  Top 5   /   Hover a move to preview");
        for (JTextArea option : options) {
            option.setText("");
            option.setToolTipText(null);
        }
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
        navigation();
        if (frame.title.startsWith("Game over")) {
            advance();
        } else if (!paused) {
            schedule(timer, frame);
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

    final class ZoneInspector extends JPanel {
        private final JToggleButton[][] buttons = new JToggleButton[2][Zone.values().length];
        final JList<String> list = new JList<>();
        private final JLabel title = new JLabel();
        private final JLabel detail = new JLabel(" ", SwingConstants.CENTER);
        private int seat;
        private Zone zone = Zone.LIBRARY;
        private java.util.List<CardView> cards = java.util.Collections.emptyList();
        private final JPanel picture = new JPanel() {
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                int i = list.getSelectedIndex();
                if (i >= 0 && i < cards.size()) {
                    int w = Math.min(300, Math.min(getWidth(), getHeight() * 5 / 7));
                    int h = w * 7 / 5;
                    g.drawImage(board.image(cards.get(i)), (getWidth() - w) / 2, (getHeight() - h) / 2, w, h, null);
                }
            }
        };

        ZoneInspector() {
            super(new BorderLayout(8, 8));
            setBorder(new EmptyBorder(8, 8, 8, 8));
            JPanel selectors = new JPanel(new GridLayout(2, 3, 4, 4));
            ButtonGroup group = new ButtonGroup();
            for (int i = 0; i < buttons.length; i++) {
                final int index = i;
                for (Zone z : Zone.values()) {
                    JToggleButton button = new JToggleButton();
                    button.setMargin(new Insets(3, 2, 3, 2));
                    button.addActionListener(e -> select(index, z));
                    group.add(button);
                    selectors.add(button);
                    buttons[i][z.ordinal()] = button;
                }
            }
            add(selectors, BorderLayout.NORTH);
            list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            list.setFixedCellHeight(26);
            list.addListSelectionListener(e -> {
                int i = list.getSelectedIndex();
                detail.setText(i < 0 || i >= cards.size() ? " " : cards.get(i).getId().toString());
                picture.repaint();
            });
            JPanel body = new JPanel(new BorderLayout(6, 6));
            body.add(title, BorderLayout.NORTH);
            picture.setBackground(new Color(0x142632));
            body.add(split(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(list), picture, 0.53));
            detail.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            body.add(detail, BorderLayout.SOUTH);
            add(body);
            refresh();
        }

        void select(int index, Zone selected) {
            seat = index;
            zone = selected;
            list.clearSelection();
            refresh();
        }

        void refresh() {
            ExhibitionPosition position = board.position;
            for (int i = 0; i < buttons.length; i++) {
                for (Zone z : Zone.values()) {
                    JToggleButton button = buttons[i][z.ordinal()];
                    int count = position == null ? 0 : z.cards(position.sides[i]).size();
                    button.setText((i == 0 ? "A" : "B") + "   /   " + z.title + "  " + count);
                    button.setSelected(i == seat && z == zone);
                }
            }
            Side side = position == null ? null : position.sides[seat];
            int selected = Math.max(0, list.getSelectedIndex());
            cards = side == null ? java.util.Collections.emptyList() : zone.cards(side);
            title.setText(side == null ? "Start a game to inspect the zones."
                    : side.name + "   /   " + zone.title + (cards.isEmpty() ? " is empty"
                    : zone == Zone.EXILE ? "   /   By owner" : "   /   Top card first"));
            String[] names = new String[cards.size()];
            for (int i = 0; i < names.length; i++) {
                CardView card = cards.get(i);
                names[i] = "  " + (i + 1) + ".   " + card.getName()
                        + (side.faceDown.contains(card.getId()) ? "   (face down)" : "")
                        + "   [" + card.getId().toString().substring(0, 3) + "]";
            }
            list.setListData(names);
            if (!cards.isEmpty()) {
                list.setSelectedIndex(Math.min(selected, cards.size() - 1));
                list.ensureIndexIsVisible(list.getSelectedIndex());
            }
            picture.repaint();
        }
    }

    private static final class SeatPanel extends JPanel {
        final JComboBox<String> bot = new JComboBox<>(new String[]{"MAD", "Monte Carlo"});
        final JSpinner skill = new JSpinner(new SpinnerNumberModel(3, 1, 10, 1));
        final JComboBox<String> deck = new JComboBox<>(ExhibitionDuel.PRESETS);
        final JButton browse = new JButton("Open deck");
        final JButton planning = new JButton("Plan...");
        StrategicPlan plan;

        private void configure() {
            StrategicPlan initial = plan == null ? new StrategicPlan(2, 8, 10, 6, true, true) : plan;
            JCheckBox enabled = new JCheckBox("Enable strategic search", plan != null);
            JSpinner turns = new JSpinner(new SpinnerNumberModel(initial.turns, 1, 3, 1));
            JSpinner actions = new JSpinner(new SpinnerNumberModel(initial.actions, 1, 12, 1));
            JSpinner candidates = new JSpinner(new SpinnerNumberModel(initial.candidates, 1, 20, 1));
            JSpinner seconds = new JSpinner(new SpinnerNumberModel(initial.seconds, 1, 15, 1));
            JCheckBox resources = new JCheckBox("Evaluate linked cards and mana", initial.resources);
            JCheckBox continuity = new JCheckBox("Prioritize searched cards", initial.continuity);
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 6));
            for (JComponent field : new JComponent[]{enabled, new JLabel("Off uses original search"),
                    new JLabel("Turns including this one"), turns, new JLabel("Voluntary actions"), actions,
                    new JLabel("Library candidates"), candidates, new JLabel("Seconds per turn"), seconds,
                    resources, continuity}) {
                form.add(field);
            }
            if (JOptionPane.showConfirmDialog(this, form, "Planning / " + bot.getSelectedItem(),
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                plan = enabled.isSelected() ? new StrategicPlan((int) turns.getValue(), (int) actions.getValue(),
                        (int) candidates.getValue(), (int) seconds.getValue(), resources.isSelected(),
                        continuity.isSelected()) : null;
                planning.setText(plan == null ? "Plan..." : plan.turns + "T...");
                planning.setToolTipText(plan == null ? "Configure strategic search" : plan.toString());
            }
        }

        SeatPanel(String title, int index) {
            super(new FlowLayout(FlowLayout.LEFT, 3, 4));
            setBorder(BorderFactory.createTitledBorder(title));
            bot.setSelectedIndex(index);
            deck.setSelectedIndex(index);
            deck.setPreferredSize(new Dimension(118, 26));
            add(bot);
            add(new JLabel("Skill"));
            add(skill);
            add(deck);
            add(browse);
            planning.setMargin(new Insets(3, 6, 3, 6));
            planning.setToolTipText("Configure strategic search");
            browse.setMargin(new Insets(3, 6, 3, 6));
            add(planning);
            planning.addActionListener(e -> configure());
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
                    (String) deck.getSelectedItem(), plan);
        }
    }
}
