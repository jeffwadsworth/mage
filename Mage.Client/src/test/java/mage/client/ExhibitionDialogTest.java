package mage.client;

import mage.player.ai.AiAnalysis;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class ExhibitionDialogTest {
    private ExhibitionDialog panel;
    private ExhibitionDuel duel;

    private void prepare() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel = new ExhibitionDialog();
            duel = panel.prepare();
            panel.pause.doClick(0);
        });
    }

    private FutureTask<Void> emit(ExhibitionDuel game, String title) {
        FutureTask<Void> task = new FutureTask<>(() -> {
            game.emit(new ExhibitionDuel.Frame(title, new String[]{"A", "B"}, "Stack", "Pass", "", false));
            return null;
        });
        Thread thread = new Thread(task);
        thread.setDaemon(true);
        thread.start();
        return task;
    }

    private void awaitRows(int count) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            FutureTask<Integer> size = new FutureTask<>(() -> panel.history.getModel().getSize());
            SwingUtilities.invokeAndWait(size);
            if (size.get() == count) {
                return;
            }
        }
        fail("Missing decision");
    }

    @Test
    public void pausedStepHistoryResumeAndStop() throws Exception {
        prepare();
        FutureTask<Void> first = emit(duel, "First");
        awaitRows(1);
        assertFalse(first.isDone());
        SwingUtilities.invokeAndWait(() -> panel.step.doClick(0));
        first.get(5, TimeUnit.SECONDS);
        FutureTask<Void> second = emit(duel, "Second");
        awaitRows(2);
        SwingUtilities.invokeAndWait(() -> {
            panel.history.setSelectedIndex(0);
            panel.step.doClick(0);
            assertEquals(1, panel.history.getSelectedIndex());
            assertFalse(second.isDone());
            panel.pause.doClick(0);
        });
        second.get(5, TimeUnit.SECONDS);
        SwingUtilities.invokeAndWait(() -> {
            panel.pause.doClick(0);
            panel.stop.doClick(0);
            assertTrue(panel.start.isEnabled());
        });
    }

    @Test
    public void stopReleasesWorkerAndDiscardsStaleFrames() throws Exception {
        prepare();
        FutureTask<Void> blocked = emit(duel, "Old");
        awaitRows(1);
        SwingUtilities.invokeAndWait(() -> {
            panel.stop.doClick(0);
            panel.prepare();
        });
        blocked.get(5, TimeUnit.SECONDS);
        emit(duel, "Too late").get(5, TimeUnit.SECONDS);
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(0, panel.history.getModel().getSize());
            panel.stop.doClick(0);
        });
    }

    @Test
    public void gameWorkerIsRecognizedByTheEngine() throws Exception {
        FutureTask<Boolean> task = new FutureTask<>(mage.util.ThreadUtils::isRunGameThread);
        ExhibitionDialog.GAME_THREADS.newThread(task).start();
        assertTrue(task.get(5, TimeUnit.SECONDS));
    }

    @Test
    public void simulationCannotPublishLiveAnalysis() {
        ExhibitionDuel game = new ExhibitionDuel(frame -> fail("Unexpected live event"));
        assertFalse(game.createSimulationForAI() instanceof AiAnalysis);
    }
}
