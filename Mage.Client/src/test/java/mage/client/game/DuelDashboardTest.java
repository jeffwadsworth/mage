package mage.client.game;

import mage.constants.PlayerAction;
import mage.view.DuelView;
import org.junit.Test;

import javax.swing.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static mage.constants.PlayerAction.*;
import static org.junit.Assert.*;

public class DuelDashboardTest {
    private DuelView scores(int a, int b, boolean paused) {
        return new DuelView("Left", "Right", a, b, paused, false, 0);
    }

    @Test
    public void symmetricBoundedMeter() {
        assertEquals(0, DuelDashboard.advantage(scores(0, 0, false)), 0);
        assertEquals(.5, DuelDashboard.advantage(scores(75, 25, false)), 0);
        assertEquals(-.5, DuelDashboard.advantage(scores(25, 75, false)), 0);
        assertEquals(1, DuelDashboard.advantage(scores(Integer.MAX_VALUE, Integer.MIN_VALUE, false)), 0);
    }

    @Test
    public void controlsFollowServerStateAndAllModesPaint() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            List<PlayerAction> sent = new ArrayList<>();
            DuelDashboard panel = new DuelDashboard(sent::add);
            assertFalse(panel.isVisible());
            panel.display(scores(23, 19, false), 1, false);
            JPanel controls = (JPanel) panel.getComponent(1);
            JButton pause = (JButton) controls.getComponent(0);
            JButton step = (JButton) controls.getComponent(1);
            JComboBox<?> mode = (JComboBox<?>) controls.getComponent(2);
            assertFalse(pause.isVisible());
            assertFalse(step.isVisible());
            panel.display(scores(23, 19, false), 1, true);
            assertTrue(pause.isVisible());
            assertFalse(step.isEnabled());
            pause.doClick(0);
            for (int i = 2; i <= 30; i++) {
                panel.display(scores(i, 14, true), i, true);
            }
            assertEquals("Resume", pause.getText());
            step.doClick(0);
            pause.doClick(0);
            assertEquals(Arrays.asList(PAUSE_AI_DUEL, STEP_AI_DUEL, RESUME_AI_DUEL), sent);
            panel.setSize(330, 240);
            panel.doLayout();
            for (int i = 0; i < 3; i++) {
                mode.setSelectedIndex(i);
                BufferedImage image = new BufferedImage(330, 240, BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics2D graphics = image.createGraphics();
                panel.paint(graphics);
                graphics.dispose();
                assertNotEquals(image.getRGB(0, 0), image.getRGB(165, 100));
            }
            panel.display(new DuelView("A", "B", 0, 0, false, true, -1), 31, true);
            assertFalse(pause.isVisible());
            assertFalse(step.isVisible());
        });
    }
}
