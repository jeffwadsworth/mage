package mage.server.game;

import mage.cards.decks.Deck;
import mage.constants.MultiplayerAttackOption;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.game.TwoPlayerDuel;
import mage.game.mulligan.MulliganType;
import mage.player.ai.ComputerPlayer7;
import mage.utils.timer.PriorityTimer;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.*;

import static mage.constants.PlayerAction.*;
import static org.assertj.core.api.Assertions.assertThat;

class DuelPlaybackTest {
    private final UUID owner = UUID.randomUUID();
    private final DuelPlayback duel = new DuelPlayback(UUID.randomUUID(), UUID.randomUUID());

    @Test
    void onlyInspectableBotDuelsGetPlayback() {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        game.addPlayer(new ComputerPlayer7("A", RangeOfInfluence.ALL, 1), new Deck());
        game.addPlayer(new ComputerPlayer7("B", RangeOfInfluence.ALL, 1), new Deck());
        assertThat(DuelPlayback.forGame(game)).isNull();
        game.getGameStates().enableLiveAnalysis(null);
        DuelPlayback playback = DuelPlayback.forGame(game);
        assertThat(playback).isNotNull();
        game.getPlayers().values().forEach(player -> {
            player.updateRange(game);
            player.setLife(player.getName().equals("A") ? 20 : 5, game, null);
        });
        playback.update(game, Collections.emptyList(), () -> {});
        assertThat(playback.view().left).isEqualTo("A");
        assertThat(playback.view().right).isEqualTo("B");
        assertThat(playback.view().leftScore).isGreaterThan(playback.view().rightScore);
        assertThat(game.getState().isGameOver()).isFalse();
        game.addPlayer(new ComputerPlayer7("C", RangeOfInfluence.ALL, 1), new Deck());
        assertThat(DuelPlayback.forGame(game)).isNull();
    }

    @Test
    void noPlaybackForHumanSeatEvenWithInspectionEnabled() {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        game.addPlayer(new ComputerPlayer7("A", RangeOfInfluence.ALL, 1), new Deck());
        game.addPlayer(new mage.player.human.HumanPlayer("B", RangeOfInfluence.ALL, 1), new Deck());
        game.getGameStates().enableLiveAnalysis(null);
        assertThat(DuelPlayback.forGame(game)).isNull();
    }

    @Test
    void onlyWatchingOwnerCanPause() {
        duel.command(owner, PAUSE_AI_DUEL, false, id -> true);
        duel.command(owner, PAUSE_AI_DUEL, true, id -> false);
        duel.checkpoint(Collections.emptyList(), paused -> {
            duel.close();
            assertThat(paused).isFalse();
        });
    }

    @Test
    void stepStopsAgainAndDisconnectReleasesWorkerAndClock() throws Exception {
        PriorityTimer running = new PriorityTimer(20, 1000, () -> {});
        PriorityTimer idle = new PriorityTimer(20, 1000, () -> {});
        running.resume();
        BlockingQueue<Boolean> updates = new LinkedBlockingQueue<>();
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            duel.command(owner, PAUSE_AI_DUEL, true, owner::equals);
            Future<?> game = worker.submit(() -> {
                for (int i = 0; i < 2; i++) {
                    duel.checkpoint(Arrays.asList(running, idle), updates::add);
                }
            });
            assertThat(updates.poll(5, TimeUnit.SECONDS)).isTrue();
            assertThat(running.isRunning()).isFalse();
            duel.release(UUID.randomUUID());
            duel.command(owner, STEP_AI_DUEL, true, owner::equals);
            assertThat(updates.poll(5, TimeUnit.SECONDS)).isTrue();
            assertThat(game.isDone()).isFalse();
            duel.release(owner);
            game.get(5, TimeUnit.SECONDS);
            assertThat(updates.remove()).isFalse();
            assertThat(running.isRunning()).isTrue();
            assertThat(idle.isRunning()).isFalse();
        } finally {
            duel.close();
            worker.shutdownNow();
        }
    }

    @Test
    void resumeAndShutdownReleasePausedWorker() {
        for (boolean shutdown : new boolean[]{false, true}) {
            duel.command(owner, PAUSE_AI_DUEL, true, owner::equals);
            java.util.List<Boolean> states = new java.util.ArrayList<>();
            duel.checkpoint(Collections.emptyList(), paused -> {
                states.add(paused);
                if (shutdown) {
                    duel.close();
                } else {
                    duel.command(owner, RESUME_AI_DUEL, true, owner::equals);
                }
            });
            assertThat(states).containsExactly(true, false);
        }
    }
}
