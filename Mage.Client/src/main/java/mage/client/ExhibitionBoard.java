package mage.client;

import mage.client.ExhibitionPosition.Item;
import mage.client.ExhibitionPosition.Link;
import mage.client.ExhibitionPosition.Preview;
import mage.client.ExhibitionPosition.Side;
import mage.client.plugins.impl.Plugins;
import mage.client.util.gui.Arrow;
import mage.client.util.audio.AudioManager;
import mage.view.CardView;
import mage.view.PermanentView;
import org.mage.card.arcane.CardPanelAttributes;
import org.mage.card.arcane.CardRendererFactory;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A private arrow layer keeps the exhibition isolated from open network tables. */
final class ExhibitionBoard extends JPanel {
    private static final Color GOLD = new Color(0xFFCF68);
    private static final Color MINT = new Color(0x70E3C4);
    private static final Color ICE = new Color(0xADC6D8);
    private static final Color ATTACK = new Color(0xFF715E);
    private static final Color BLOCK = new Color(0x6EB5FF);
    private static final Color TARGET = new Color(0xEB96FF);
    private static final int RAIL = 118;
    private final Arrow arrow = new Arrow();
    private final Map<UUID, Rectangle> bounds = new HashMap<>();
    private final Map<Rectangle, CardView> cards = new LinkedHashMap<>();
    private final Map<Rectangle, String> tips = new HashMap<>();
    enum Zone {
        LIBRARY("Library"), GRAVEYARD("Graveyard"), EXILE("Exile");

        final String title;

        Zone(String title) {
            this.title = title;
        }

        List<CardView> cards(Side side) {
            return this == LIBRARY ? side.library : this == GRAVEYARD ? side.graveyard : side.exile;
        }
    }

    final JButton[][] zones = new JButton[2][Zone.values().length];
    private final Map<String, BufferedImage> images = new LinkedHashMap<String, BufferedImage>(128, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> eldest) {
            return size() > 96;
        }
    };
    ExhibitionPosition position;
    Preview currentPreview() {
        return preview;
    }
    private Preview preview;
    private Point pointer;
    private int row;
    private long animationStart;
    private final Timer animation = new Timer(24, e -> {
        if (System.nanoTime() - animationStart >= 220_000_000L) {
            ((Timer) e.getSource()).stop();
        }
        repaint();
    });

    void transition(ExhibitionPosition old, ExhibitionPosition next, boolean audio) {
        if (old == null || next == null) {
            return;
        }
        boolean newStack = !next.stack.isEmpty()
                && (old.stack.isEmpty() || !old.stack.get(0).id.equals(next.stack.get(0).id));
        boolean attack = newLink(old, next, ExhibitionPosition.Kind.ATTACK);
        boolean block = newLink(old, next, ExhibitionPosition.Kind.BLOCK);
        if (attack || block || newStack) {
            animationStart = System.nanoTime();
            animation.restart();
            if (audio) {
                if (block) {
                    AudioManager.playBlock();
                } else if (attack) {
                    AudioManager.playAttack();
                } else {
                    AudioManager.playStackNew();
                }
            }
        }
    }

    private static boolean newLink(ExhibitionPosition old, ExhibitionPosition next, ExhibitionPosition.Kind kind) {
        return next.links.stream().anyMatch(link -> link.kind == kind
                && old.links.stream().noneMatch(prev -> prev.kind == kind
                && prev.from.equals(link.from) && prev.to.equals(link.to)));
    }

    ExhibitionBoard() {
        setBackground(new Color(0x0E1A23));
        setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        setLayout(null);
        for (JButton[] seat : zones) {
            for (Zone zone : Zone.values()) {
                JButton button = new JButton(zone.title);
                button.setMargin(new Insets(0, 2, 0, 2));
                button.setFont(getFont().deriveFont(Font.BOLD, 12f));
                button.setToolTipText("Inspect " + zone.title.toLowerCase() + " at this decision");
                button.setVisible(false);
                seat[zone.ordinal()] = button;
                add(button);
            }
        }
        setToolTipText("");
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mouseMoved(MouseEvent e) {
                pointer = e.getPoint();
                repaint();
            }

            @Override
            public void mouseExited(MouseEvent e) {
                pointer = null;
                repaint();
            }

        };
        addMouseMotionListener(mouse);
        addMouseListener(mouse);
    }

    private int rowHeight() {
        return Math.max(54, (getHeight() - 46) / 6);
    }

    @Override
    public void doLayout() {
        int height = rowHeight();
        for (int seat = 0; seat < zones.length; seat++) {
            int top = seat == 1 ? 0 : 3 * height + 46;
            int y = top + (3 * height - 118) / 2 + 48;
            for (JButton button : zones[seat]) {
                button.setBounds(6, y, RAIL - 12, 22);
                y += 24;
            }
        }
    }

    void showPosition(ExhibitionPosition position, Preview preview) {
        animation.stop();
        this.position = position;
        for (int seat = 0; seat < zones.length; seat++) {
            for (Zone zone : Zone.values()) {
                JButton button = zones[seat][zone.ordinal()];
                button.setVisible(position != null);
                if (position != null) {
                    Side side = position.sides[seat];
                    button.setText(zone.title + "  " + zone.cards(side).size());
                    button.getAccessibleContext().setAccessibleName(side.name + " " + button.getText());
                }
            }
        }
        revalidate();
        this.preview = preview;
        repaint();
    }

    @Override
    public String getToolTipText(MouseEvent e) {
        for (Map.Entry<Rectangle, String> entry : tips.entrySet()) {
            if (entry.getKey().contains(e.getPoint())) {
                return entry.getValue();
            }
        }
        return null;
    }

    BufferedImage image(CardView card) {
        String key = card.getRenderSignature();
        BufferedImage cached = images.get(key);
        if (cached != null) {
            return cached;
        }
        BufferedImage result = new BufferedImage(300, 420, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = result.createGraphics();
        try {
            quality(g);
            BufferedImage art = Plugins.instance.getOriginalImage(card);
            if (art != null) {
                g.drawImage(art, 0, 0, 300, 420, null);
            } else {
                new CardRendererFactory().create(card).draw(g,
                        new CardPanelAttributes(300, 420, false, false, card.isTransformed()), result);
            }
        } finally {
            g.dispose();
        }
        images.put(key, result);
        return result;
    }

    private static void quality(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            quality(g);
            cards.clear();
            bounds.clear();
            tips.clear();
            if (position == null) {
                g.setColor(MINT);
                g.setFont(getFont().deriveFont(Font.BOLD, 22f));
                g.drawString("AI exhibition", 32, 60);
                g.setFont(getFont().deriveFont(14f));
                g.setColor(ICE);
                g.drawString("Start a duel to watch both hands and the battlefield.", 32, 91);
                return;
            }
            row = rowHeight();
            drawSide(g, position.sides[1], 0, true);
            drawSide(g, position.sides[0], 3 * row + 46, false);
            drawStack(g);
            arrow.setSize(getSize());
            for (Link link : position.links) {
                drawLink(g, link);
            }
            if (preview != null) {
                for (Link link : preview.links) {
                    drawLink(g, link);
                }
            }
            if (pointer != null) {
                CardView hovered = null;
                for (Map.Entry<Rectangle, CardView> card : cards.entrySet()) {
                    if (card.getKey().contains(pointer)) {
                        hovered = card.getValue();
                    }
                }
                if (hovered != null) {
                    int w = Math.min(300, Math.min(getWidth() / 2, (getHeight() - 50) * 5 / 7));
                    int x = pointer.x < getWidth() / 2 ? getWidth() - w - 12 : 12;
                    int y = (getHeight() - w * 7 / 5) / 2;
                    g.drawImage(image(hovered), x, y, w, w * 7 / 5, null);
                    badge(g, x, y + w * 7 / 5, hovered.getName() + "  [" + shortId(hovered.getId()) + "]", MINT);
                }
            }
        } finally {
            g.dispose();
        }
    }

    private void drawSide(Graphics2D g, Side side, int top, boolean far) {
        int hand = far ? top : top + 2 * row;
        int front = far ? top + 2 * row : top;
        g.setColor(new Color(0x19313D));
        g.fillRect(0, top, getWidth(), 3 * row);
        g.setColor(new Color(0x142632));
        g.fillRect(0, hand, getWidth(), row);
        g.setColor(new Color(0x19413F));
        g.fillRect(0, front, getWidth(), row);
        int y = top + (3 * row - 118) / 2 + 5;
        Rectangle plate = new Rectangle(6, y - 5, RAIL - 12, 48);
        g.setColor(new Color(0x0E1A23));
        g.fillRoundRect(plate.x, plate.y, plate.width, plate.height, 12, 12);
        bounds.put(side.id, plate);
        g.setColor(side.active ? MINT : ICE);
        g.setFont(getFont().deriveFont(Font.BOLD));
        g.drawString(side.name, 12, y + 10);
        g.setFont(getFont().deriveFont(Font.BOLD, 23f));
        g.drawString(side.life + " life", 12, y + 36);
        g.setFont(getFont());
        g.setColor(ICE);
        for (Zone zone : Zone.values()) {
            Rectangle button = zones[far ? 1 : 0][zone.ordinal()].getBounds();
            for (CardView card : zone.cards(side)) {
                bounds.put(card.getId(), button);
            }
        }
        g.drawString("HAND   " + side.hand.size(), 12, far ? top + 16 : top + 3 * row - 6);
        g.drawString("CREATURES", 12, far ? top + 3 * row - 6 : top + 16);
        drawRow(g, side.hand, hand);
        drawRow(g, side.resources, top + row);
        drawRow(g, side.creatures, front);
    }

    private void drawRow(Graphics2D g, List<CardView> list, int y) {
        if (list.isEmpty()) {
            return;
        }
        int h = row - 20;
        int w = h * 5 / 7;
        int available = getWidth() - RAIL;
        int stride = Math.min(h + 8, Math.max(1, (available - h) / Math.max(1, list.size() - 1)));
        int x = RAIL + (available - h - stride * (list.size() - 1)) / 2;
        for (CardView card : list) {
            PermanentView p = card instanceof PermanentView ? (PermanentView) card : null;
            boolean tapped = p != null && p.isTapped();
            int width = tapped ? h : w;
            int height = tapped ? w : h;
            Rectangle r = new Rectangle(x + (h - width) / 2, y + 3 + (h - height) / 2, width, height);
            bounds.put(card.getId(), r);
            cards.put(r, card);
            Graphics2D cg = (Graphics2D) g.create();
            cg.translate(r.x, r.y);
            if (tapped) {
                cg.translate(h, 0);
                cg.rotate(Math.PI / 2);
            }
            cg.drawImage(image(card), 0, 0, w, h, null);
            cg.dispose();
            if (preview != null && preview.sources.contains(card.getId())) {
                g.setColor(GOLD);
                g.setStroke(new BasicStroke(3));
                g.drawRoundRect(r.x - 1, r.y - 1, width + 2, height + 2, 6, 6);
            }
            if (p != null) {
                if (p.getDamage() > 0) {
                    badge(g, r.x, r.y + height - 14, "-" + p.getDamage(), ATTACK);
                }
                if (p.getCounters() != null && !p.getCounters().isEmpty()) {
                    badge(g, r.x, r.y, p.getCounters().get(0).getCount() + " " + p.getCounters().get(0).getName(), GOLD);
                }
                if (p.isCreature()) {
                    badge(g, r.x + width - 30, r.y + height - 14, p.getPower() + "/" + p.getToughness(),
                            p.getDamage() > 0 ? ATTACK : Color.WHITE);
                }
            }
            g.setFont(getFont().deriveFont(11f));
            g.setColor(Color.WHITE);
            int limit = Math.min(h + 6, list.size() == 1 ? available : stride);
            String label = fit(g, card.getName(), limit);
            g.drawString(label, x + (h - g.getFontMetrics().stringWidth(label)) / 2, y + row - 3);
            x += stride;
        }
    }

    private void drawStack(Graphics2D g) {
        int y = row * 3;
        g.setFont(getFont().deriveFont(Font.BOLD));
        g.setColor(ICE);
        g.drawString("STACK   " + position.stack.size(), 12, y + 27);
        int width = Math.min(155, (getWidth() - RAIL) / Math.max(1, position.stack.size()));
        int x = RAIL;
        for (Item item : position.stack) {
            Rectangle r = new Rectangle(x, y + 5, width - 3, 36);
            bounds.put(item.id, r);
            tips.put(r, item.name + " / " + item.rule);
            g.setColor(animation.isRunning() && x == RAIL ? new Color(0x694876) : new Color(0x463651));
            g.fillRoundRect(x, y + 5, width - 3, 36, 9, 9);
            if (item.spell != null) {
                g.drawImage(image(item.spell), x + 3, y + 7, 23, 32, null);
            }
            g.setColor(Color.WHITE);
            int offset = item.spell == null ? 6 : 30;
            g.drawString(fit(g, item.name, width - offset - 6), x + offset, y + 27);
            x += width;
        }
        if (position.stack.isEmpty()) {
            g.setColor(preview == null ? ICE : GOLD);
            g.drawString(preview == null ? "Empty" : "Preview  /  Before this decision", RAIL, y + 27);
        }
    }

    private void drawLink(Graphics2D g, Link link) {
        Rectangle a = bounds.get(link.from);
        Rectangle b = bounds.get(link.to);
        if (a == null || b == null) {
            return;
        }
        Color color;
        switch (link.kind) {
            case ATTACK: color = ATTACK; break;
            case BLOCK: color = BLOCK; break;
            case TARGET: color = TARGET; break;
            case ATTACH: color = MINT; break;
            default: color = GOLD;
        }
        arrow.setColor(color);
        arrow.setBodyWidth(link.kind == ExhibitionPosition.Kind.ATTACH ? 3 : 7);
        arrow.setHeadSize(13);
        arrow.setOpacity(preview != null && link.kind != ExhibitionPosition.Kind.PREVIEW ? .27f : .88f);
        double progress = animation.isRunning()
                ? Math.min(1.0, (System.nanoTime() - animationStart) / 220_000_000.0) : 1.0;
        int x = (int) a.getCenterX();
        int y = (int) a.getCenterY();
        double endX = (position.sides[0].id.equals(link.to) || position.sides[1].id.equals(link.to)) ? b.getMaxX() - 5 : b.getCenterX();
        arrow.setArrowLocation(x, y, x + (int) ((endX - x) * progress),
                y + (int) ((b.getCenterY() - y) * progress));
        Graphics2D layer = (Graphics2D) g.create();
        layer.setStroke(new BasicStroke(1));
        arrow.paint(layer);
        layer.dispose();
    }

    private static String shortId(UUID id) {
        return id.toString().substring(0, 3);
    }

    private static String fit(Graphics2D g, String name, int width) {
        if (g.getFontMetrics().stringWidth(name) <= width) {
            return name;
        }
        int i = name.length();
        while (i > 0 && g.getFontMetrics().stringWidth(name.substring(0, i) + "...") > width) {
            i--;
        }
        return i == 0 ? "" : name.substring(0, i) + "...";
    }

    private void badge(Graphics2D g, int x, int y, String text, Color color) {
        g.setFont(getFont().deriveFont(Font.BOLD, 11f));
        g.setColor(new Color(0x101720));
        g.fillRoundRect(x, y, g.getFontMetrics().stringWidth(text) + 8, 16, 6, 6);
        g.setColor(color);
        g.drawString(text, x + 4, y + 12);
    }
}
