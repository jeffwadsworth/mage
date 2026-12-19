package mage.server.game;

import mage.constants.PlayerAction;
import mage.game.Game;
import mage.player.ai.score.GameStateEvaluator2;
import mage.players.Player;
import mage.utils.timer.PriorityTimer;
import mage.view.DuelView;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Wait only on the game worker, outside controller and watcher locks. */
final class DuelPlayback {
    private final UUID left;
    private final UUID right;
    private UUID pausedBy;
    private boolean waiting;
    private boolean step;
    private boolean closed;
    private volatile DuelView snapshot;

    static DuelPlayback forGame(Game game) {
        if (game.getPlayers().size() != 2 || game.getGameStates() == null
                || !game.getGameStates().canInspect(null)
                || game.getPlayers().values().stream().anyMatch(Player::isHuman)) {
            return null;
        }
        List<Player> seats = new ArrayList<>(game.getPlayers().values());
        return new DuelPlayback(seats.get(0).getId(), seats.get(1).getId());
    }

    DuelPlayback(UUID left, UUID right) {
        this.left = left;
        this.right = right;
    }

    DuelView view() {
        return snapshot;
    }

    synchronized void command(UUID user, PlayerAction action, boolean owner, Predicate<UUID> watching) {
        if (closed || !owner || user == null || !watching.test(user)) {
            return;
        }
        switch (action) {
            case PAUSE_AI_DUEL:
                pausedBy = user;
                break;
            case RESUME_AI_DUEL:
                release(user);
                break;
            case STEP_AI_DUEL:
                if (waiting && user.equals(pausedBy)) {
                    step = true;
                    notifyAll();
                }
                break;
            default:
                break;
        }
    }

    synchronized void release(UUID user) {
        if (user.equals(pausedBy)) {
            pausedBy = null;
            step = false;
            notifyAll();
        }
    }

    synchronized void close() {
        closed = true;
        pausedBy = null;
        step = false;
        notifyAll();
    }

    void update(Game game, Collection<PriorityTimer> timers, Runnable publish) {
        Player a = game.getPlayer(left);
        Player b = game.getPlayer(right);
        boolean finished = game.getState().isGameOver();
        if (finished) {
            close();
        }
        GameStateEvaluator2.PlayerEvaluateScore score = finished ? null
                : GameStateEvaluator2.evaluatePosition(game, a, b, true);
        int winner = a.hasWon() ? 1 : b.hasWon() ? -1 : 0;
        checkpoint(timers, paused -> {
            snapshot = new DuelView(a.getName(), b.getName(), finished ? 0 : score.getPlayerScore(),
                    finished ? 0 : score.getOpponentScore(), paused, finished, winner);
            publish.run();
        });
    }

    void checkpoint(Collection<PriorityTimer> timers, Consumer<Boolean> publish) {
        boolean pause;
        synchronized (this) {
            pause = waiting = pausedBy != null;
        }
        if (pause) {
            List<PriorityTimer> running = new ArrayList<>();
            try {
                for (PriorityTimer timer : timers) {
                    if (timer.isRunning()) {
                        timer.pause();
                        running.add(timer);
                    }
                }
                publish.accept(true);
                synchronized (this) {
                    while (pausedBy != null && !step) {
                        wait();
                    }
                    if (step) {
                        step = false;
                        return;
                    }
                }
            } catch (InterruptedException interrupted) {
                close();
                Thread.currentThread().interrupt();
            } finally {
                synchronized (this) {
                    waiting = false;
                }
                running.forEach(PriorityTimer::resume);
            }
        }
        publish.accept(false);
    }
}
