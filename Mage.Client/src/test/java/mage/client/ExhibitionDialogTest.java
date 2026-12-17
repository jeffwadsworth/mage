package mage.client;

import mage.abilities.common.PassAbility;
import mage.cards.Card;
import mage.cards.CardSetInfo;
import mage.cards.basiclands.Swamp;
import mage.constants.Rarity;
import mage.constants.RangeOfInfluence;
import mage.player.ai.AiAnalysis;
import mage.player.ai.ComputerPlayer7;
import mage.player.ai.StrategicPlan;
import mage.abilities.common.SimpleActivatedAbility;
import mage.abilities.effects.common.ReturnFromGraveyardToBattlefieldTargetEffect;
import mage.abilities.costs.mana.GenericManaCost;
import mage.target.common.TargetCardInYourGraveyard;
import mage.target.common.TargetCardInLibrary;
import mage.constants.Outcome;
import mage.MageItem;
import mage.players.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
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
    public void replayAndBackDoNotAdvanceLiveGame() throws Exception {
        prepare();
        FutureTask<Void> first = emit(duel, "Before");
        awaitRows(1);
        SwingUtilities.invokeAndWait(() -> panel.step.doClick(0));
        first.get(5, TimeUnit.SECONDS);
        FutureTask<Void> second = emit(duel, "After");
        awaitRows(2);
        SwingUtilities.invokeAndWait(() -> {
            panel.back.doClick(0);
            assertEquals("Before", panel.history.getSelectedValue().title);
            assertFalse(panel.back.isEnabled());
            panel.latest.doClick(0);
            assertEquals("After", panel.history.getSelectedValue().title);
            panel.replay.doClick(0);
            assertEquals(0, panel.history.getSelectedIndex());
            panel.replayNext();
            assertEquals(1, panel.history.getSelectedIndex());
            assertFalse(second.isDone());
            panel.stop.doClick(0);
            panel.replay.doClick(0);
            assertEquals(0, panel.history.getSelectedIndex());
            panel.step.doClick(0);
            assertEquals("After", panel.history.getSelectedValue().title);
        });
        second.get(5, TimeUnit.SECONDS);
    }

    @Test
    public void candidatePreviewUsesDetachedFullIdsAndRestoresPosition() throws Exception {
        prepare();
        UUID creature = UUID.fromString("abc00000-0000-0000-0000-000000000001");
        UUID attacker = UUID.fromString("abc00000-0000-0000-0000-000000000002");
        List<UUID> targets = new ArrayList<>(Collections.singletonList(attacker));
        ExhibitionPosition.Preview candidate = new ExhibitionPosition.Preview(
                Collections.singletonMap(creature, targets));
        targets.clear();
        assertEquals(creature, candidate.links.get(0).from);
        assertEquals(attacker, candidate.links.get(0).to);
        ExhibitionPosition before = position();
        ExhibitionPosition after = position();
        FutureTask<Void> worker = new FutureTask<>(() -> {
            duel.emit(new ExhibitionDuel.Frame("Block", new String[]{"A", "B"}, "", "Pass\nBlock", "", false,
                    before, after, Arrays.asList(new ExhibitionPosition.Preview(Collections.emptyMap()), candidate)));
            return null;
        });
        ExhibitionDialog.GAME_THREADS.newThread(worker).start();
        awaitRows(1);
        SwingUtilities.invokeAndWait(() -> {
            assertSame(after, panel.board.position);
            panel.preview(1);
            assertSame(before, panel.board.position);
            assertSame(candidate, panel.board.currentPreview());
            panel.preview(0);
            assertTrue(panel.board.currentPreview().links.isEmpty());
            panel.preview(-1);
            assertSame(after, panel.board.position);
            assertNull(panel.board.currentPreview());
            assertFalse(worker.isDone());
            panel.stop.doClick(0);
        });
        worker.get(5, TimeUnit.SECONDS);
    }

    @Test
    public void strategyValuesOnlyCompatibleResourcesAndSurvivesCopies() {
        duel = new ExhibitionDuel(frame -> fail());
        ComputerPlayer7 player = new ComputerPlayer7("A", RangeOfInfluence.ALL, 1);
        StrategicPlan plan = new StrategicPlan(3, 8, 10, 4, true, true);
        player.setStrategy(plan);
        assertSame(plan, player.copy().getStrategy());
        Card resource = swamp(player);
        player.getGraveyard().add(resource);
        Card provider = swamp(player);
        player.getHand().add(provider);
        int before = plan.potential(duel, player);
        SimpleActivatedAbility ability = new SimpleActivatedAbility(
                new ReturnFromGraveyardToBattlefieldTargetEffect(), new GenericManaCost(1));
        ability.addTarget(new TargetCardInYourGraveyard(mage.filter.StaticFilters.FILTER_CARD_CREATURE));
        provider.addAbility(ability);
        assertEquals(before, plan.potential(duel, player));
        SimpleActivatedAbility compatible = new SimpleActivatedAbility(
                new ReturnFromGraveyardToBattlefieldTargetEffect(), new GenericManaCost(1));
        compatible.addTarget(new TargetCardInYourGraveyard());
        provider.addAbility(compatible);
        assertTrue(plan.potential(duel, player) > before);
        player.getHand().clear();
        assertEquals(before, plan.potential(duel, player));
        assertEquals(0, new StrategicPlan(2, 8, 10, 4, false, true).potential(duel, player));
    }

    @Test
    public void librarySearchAvoidsExchangingForAnIdenticalCopy() {
        duel = new ExhibitionDuel(frame -> fail());
        ComputerPlayer7 player = new ComputerPlayer7("A", RangeOfInfluence.ALL, 1);
        StrategicPlan plan = new StrategicPlan(2, 8, 10, 4, true, true);
        Card same = swamp(player);
        Card different = new mage.cards.basiclands.Forest(player.getId(),
                new CardSetInfo("Forest", "M10", "246", Rarity.LAND));
        duel.loadCards(Collections.singleton(different), player.getId());
        List<MageItem> choices = new ArrayList<>(Arrays.asList(same, different));
        plan.prioritize(duel, player, new TargetCardInLibrary(), Outcome.Benefit, choices, null, same.getName());
        assertSame(different, choices.get(0));
        assertEquals(2, choices.size());
        assertNull(mage.util.CardUtil.getCardNameForSameNameSearch(null));
    }

    @Test
    public void planningLimitsArePerSeatAndBounded() {
        StrategicPlan plan = new StrategicPlan(100, 100, 100, -1, true, false);
        assertEquals(3, plan.turns);
        assertEquals(12, plan.actions);
        assertEquals(20, plan.candidates);
        assertEquals(1, plan.seconds);
        assertSame(plan, new ExhibitionDuel.Seat(false, 3, "Test", plan).strategy);
        assertNull(new ExhibitionDuel.Seat(true, 3, "Test").strategy);
    }

    private Card swamp(Player player) {
        Card card = new Swamp(player.getId(), new CardSetInfo("Swamp", "M10", "238", Rarity.LAND));
        duel.loadCards(Collections.singleton(card), player.getId());
        return card;
    }

    @Test
    public void zoneSnapshotsKeepOrderOwnerAndFaceDownState() throws Exception {
        duel = new ExhibitionDuel(frame -> fail());
        Player a = new ComputerPlayer7("A", RangeOfInfluence.ALL, 1);
        Player b = new ComputerPlayer7("B", RangeOfInfluence.ALL, 1);
        Player[] seats = {a, b};
        Card bottom = swamp(a);
        Card top = swamp(a);
        a.getLibrary().putOnTop(bottom, duel);
        a.getLibrary().putOnTop(top, duel);
        Card first = swamp(b);
        Card last = swamp(b);
        b.getGraveyard().add(first);
        b.getGraveyard().add(last);
        Card hidden = swamp(a);
        duel.getExile().add(UUID.randomUUID(), "Delayed", hidden);
        hidden.setFaceDown(true, duel);
        duel.getExile().add(swamp(b));
        ExhibitionPosition before = new ExhibitionPosition(duel, seats);
        assertEquals(top.getId(), a.getLibrary().getFromTop(duel).getId());
        a.getLibrary().removeFromTop(duel);
        b.getGraveyard().clear();
        hidden.setFaceDown(false, duel);
        duel.getExile().removeCard(hidden);
        ExhibitionPosition after = new ExhibitionPosition(duel, seats);
        mage.game.permanent.PermanentCard land = new mage.game.permanent.PermanentCard(swamp(a), a.getId(), duel);
        land.setTapped(true);
        after.sides[0].resources.add(new mage.view.PermanentView(land, null, a.getId(), duel));
        after.sides[0].resources.get(0).getCardIcons().add(mage.abilities.icon.CardIconImpl.FACE_DOWN);
        assertEquals(2, before.sides[0].library.size());
        assertEquals(top.getId(), before.sides[0].library.get(0).getId());
        assertEquals(bottom.getId(), after.sides[0].library.get(0).getId());
        assertEquals(last.getId(), before.sides[1].graveyard.get(0).getId());
        assertTrue(after.sides[1].graveyard.isEmpty());
        assertEquals(1, before.sides[0].exile.size());
        assertTrue(before.sides[0].faceDown.contains(hidden.getId()));
        assertTrue(after.sides[0].exile.isEmpty());
        assertEquals(1, after.sides[1].exile.size());

        ExhibitionPosition.Preview preview = new ExhibitionPosition.Preview(
                Collections.singletonMap(top.getId(), Collections.singletonList(hidden.getId())));
        ExhibitionDuel.Frame frame = new ExhibitionDuel.Frame("Decision", new String[]{"A", "B"},
                "Stack", "1. Play 32 pts", "Log", false, before, after, Collections.singletonList(preview));
        ExhibitionDuel.Frame end = new ExhibitionDuel.Frame("End", frame.boards, "", "", "", true,
                null, after, Collections.emptyList());
        java.nio.file.Path file = java.nio.file.Files.createTempFile("game", ".xmage-replay");
        try {
            new ExhibitionReplay(Arrays.asList(frame, end), 0).save(file);
            ExhibitionReplay loaded = ExhibitionReplay.load(file);
            ExhibitionDuel.Frame restored = loaded.frames.get(0);
            mage.view.PermanentView resource = (mage.view.PermanentView) restored.after.sides[0].resources.get(0);
            assertTrue(resource.isTapped());
            assertEquals(mage.abilities.icon.CardIconImpl.FACE_DOWN.getIconType(),
                    resource.getCardIcons().get(0).getIconType());
            assertEquals(land.getId(), resource.getMutateView().getId());
            assertEquals(frame.moves, restored.moves);
            assertEquals(frame.events, restored.events);
            assertEquals(frame.stack, restored.stack);
            assertEquals(top.getId(), restored.before.sides[0].library.get(0).getId());
            assertEquals(last.getId(), restored.before.sides[1].graveyard.get(0).getId());
            assertTrue(restored.before.sides[0].faceDown.contains(hidden.getId()));
            assertTrue(restored.after.sides[0].exile.isEmpty());
            assertEquals(hidden.getId(), restored.previews.get(0).links.get(0).to);
            assertTrue(loaded.frames.get(1).automatic);
            SwingUtilities.invokeAndWait(() -> {
                panel = new ExhibitionDialog();
                panel.openReplay(loaded);
                assertEquals(0, panel.history.getSelectedIndex());
                panel.preview(0);
                assertSame(restored.before, panel.board.position);
                panel.step.doClick(0);
                assertEquals(1, panel.history.getSelectedIndex());
                assertTrue(panel.saveReplay.isEnabled());
                assertFalse(panel.pause.isEnabled());
            });
            byte[] bytes = java.nio.file.Files.readAllBytes(file);
            java.nio.file.Files.write(file, Arrays.copyOf(bytes, bytes.length - 1));
            try {
                ExhibitionReplay.load(file);
                fail("Truncated recording accepted");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("invalid"));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    public void allSixButtonsOpenEvenEmptyZonesAndPause() throws Exception {
        prepare();
        SwingUtilities.invokeAndWait(() -> {
            panel.pause.doClick(0);
            panel.board.showPosition(position(), null);
            panel.board.setSize(480, 370);
            panel.board.doLayout();
            for (javax.swing.JButton[] buttons : panel.board.zones) {
                for (javax.swing.JButton button : buttons) {
                    assertTrue(button.isVisible());
                    assertTrue(panel.board.getBounds().contains(button.getBounds()));
                    panel.views.setSelectedComponent(panel.board);
                    button.doClick(0);
                    assertSame(panel.zones, panel.views.getSelectedComponent());
                    assertEquals("Resume", panel.pause.getText());
                    assertEquals(0, panel.zones.list.getModel().getSize());
                }
            }
            panel.stop.doClick(0);
        });
    }

    @Test
    public void replayReopensAtBookmarkAndKeepsLaterDecisions() throws Exception {
        duel = new ExhibitionDuel(frame -> fail());
        ExhibitionPosition board = position();
        List<ExhibitionDuel.Frame> frames = new ArrayList<>();
        for (String title : Arrays.asList("Opening", "Bookmark", "Final")) {
            frames.add(new ExhibitionDuel.Frame(title, new String[]{"A", "B"}, "", "", "", false,
                    null, board, Collections.emptyList()));
        }
        java.nio.file.Path file = java.nio.file.Files.createTempFile("bookmark", ".xmage-replay");
        try {
            new ExhibitionReplay(frames, 1).save(file);
            ExhibitionReplay copy = ExhibitionReplay.load(file);
            SwingUtilities.invokeAndWait(() -> {
                panel = new ExhibitionDialog();
                assertFalse(panel.saveReplay.isEnabled());
                panel.openReplay(copy);
                assertEquals("Bookmark", panel.history.getSelectedValue().title);
                panel.latest.doClick(0);
                assertEquals("Final", panel.history.getSelectedValue().title);
                panel.replay.doClick(0);
                assertEquals("Opening", panel.history.getSelectedValue().title);
                panel.replay.doClick(0);
            });
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    public void replayKeepsBlocksWhenDefenderHasLeftPlay() throws Exception {
        duel = new ExhibitionDuel(frame -> fail());
        ExhibitionPosition board = position();
        java.util.UUID attacker = java.util.UUID.randomUUID();
        board.links.clear();
        board.links.add(new ExhibitionPosition.Link(attacker, null, ExhibitionPosition.Kind.ATTACK));
        board.links.add(new ExhibitionPosition.Link(java.util.UUID.randomUUID(), attacker, ExhibitionPosition.Kind.BLOCK));
        ExhibitionDuel.Frame frame = new ExhibitionDuel.Frame("Combat", new String[]{"A", "B"}, "", "", "", false,
                board, board, Collections.emptyList());
        java.nio.file.Path file = java.nio.file.Files.createTempFile("combat", ".xmage-replay");
        try {
            new ExhibitionReplay(Collections.singletonList(frame), 0).save(file);
            ExhibitionDuel.Frame loaded = ExhibitionReplay.load(file).frames.get(0);
            for (ExhibitionPosition saved : Arrays.asList(loaded.before, loaded.after)) {
                assertEquals(1, saved.links.size());
                assertEquals(ExhibitionPosition.Kind.BLOCK, saved.links.get(0).kind);
                assertEquals(attacker, saved.links.get(0).to);
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    @Test
    public void rejectsUnknownReplayVersion() throws Exception {
        java.nio.file.Path file = java.nio.file.Files.createTempFile("future", ".xmage-replay");
        try {
            try (java.io.DataOutputStream out = new java.io.DataOutputStream(
                    new java.util.zip.GZIPOutputStream(java.nio.file.Files.newOutputStream(file)))) {
                out.writeUTF("XMage exhibition 99");
            }
            try {
                ExhibitionReplay.load(file);
                fail("Unsupported version accepted");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("version"));
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file);
        }
    }

    private ExhibitionPosition position() {
        Player a = new ComputerPlayer7("A", RangeOfInfluence.ALL, 1);
        Player b = new ComputerPlayer7("B", RangeOfInfluence.ALL, 1);
        return new ExhibitionPosition(duel, new Player[]{a, b});
    }

    @Test
    public void passAndCombatKeepOnePreviewPerRank() {
        ExhibitionDuel game = new ExhibitionDuel(frame -> fail("Simulation leaked to history"));
        assertEquals("Pass priority", AiAnalysis.describe(game, new PassAbility()));
        assertEquals("No attacks", AiAnalysis.describe(game, Collections.emptyMap(), true));
        assertEquals("No blocks", AiAnalysis.describe(game, Collections.emptyMap(), false));
        assertEquals(3, game.candidateCount());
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
