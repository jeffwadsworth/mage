package mage.player.ai;

import mage.game.Game;
import mage.game.GameStates;
import mage.player.ai.MCTSPlayer.NextAction;
import mage.players.Player;
import mage.util.ThreadUtils;
import mage.util.XmageThreadFactory;
import org.apache.log4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Root-parallel open-loop MCTS. Only the root statistics cross worker boundaries. */
final class FullPlayout {
    private static final Logger LOG = Logger.getLogger(FullPlayout.class);
    private static final int THREADS = Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(),
            Integer.getInteger("xmage.fullmc.threads", 4)));
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(THREADS, THREADS, 30,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(THREADS * 4),
            new XmageThreadFactory(ThreadUtils.THREAD_PREFIX_AI_SIMULATION_MCTS));

    static {
        POOL.allowCoreThreadTimeOut(true);
    }

    static final class Stats {
        final String key;
        int attempts;
        int wins;
        int draws;
        int losses;

        Stats(String key) {
            this.key = key;
        }

        int games() {
            return wins + draws + losses;
        }

        double mean() {
            return games() == 0 ? 0.5 : (wins + draws * 0.5) / games();
        }

        // One neutral prior prevents a single quick win from outweighing many
        // consistent wins. Unfinished games are never recorded as draws.
        double estimate() {
            return (wins + draws * 0.5 + 0.5) / (games() + 1);
        }

        void record(double value) {
            if (value == 1) {
                wins++;
            } else if (value == 0) {
                losses++;
            } else if (value == 0.5) {
                draws++;
            }
        }
    }

    static final class Root {
        final Map<String, Stats> results = new LinkedHashMap<>();
        int attempts;
        boolean closed;

        Root(List<MCTSNodeNextAction> moves) {
            for (MCTSNodeNextAction move : moves) {
                results.putIfAbsent(move.key, new Stats(move.key));
            }
        }

        // Reserve visits before dispatch so concurrent searches spread out immediately.
        synchronized Stats reserve() {
            if (closed) {
                return null;
            }
            Stats best = null;
            double high = Double.NEGATIVE_INFINITY;
            for (Stats row : results.values()) {
                double score = row.attempts == 0 ? Double.POSITIVE_INFINITY
                        : row.mean() + Math.sqrt(2 * Math.log(attempts) / row.attempts);
                if (score > high) {
                    high = score;
                    best = row;
                }
            }
            best.attempts++;
            attempts++;
            return best;
        }

        synchronized void commit(Stats row, double reward) {
            if (!closed) {
                row.record(reward);
            }
        }

        synchronized void close() {
            closed = true;
        }
    }

    static MCTSNodeNextAction search(Game live, UUID actor, NextAction decision, int skill) {
        Game start = new MCTSExecutor(actor, skill).sample(live);
        List<MCTSNodeNextAction> moves = choices(start, actor, decision);
        if (moves.size() <= 1) {
            return moves.isEmpty() ? null : moves.get(0);
        }
        Collections.shuffle(moves);
        Root root = new Root(moves);
        long millis = Math.max(1, Math.min(30000, Integer.getInteger("xmage.fullmc.millis", 1500 + 500 * skill)));
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        List<Future<?>> jobs = new ArrayList<>();
        try {
            for (int i = 0; i < THREADS; i++) {
                Game snapshot = start.createSimulationForAI();
                jobs.add(POOL.submit(() -> new Tree(actor, deadline).run(snapshot, decision, root)));
            }
            for (Future<?> job : jobs) {
                job.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            }
        } catch (TimeoutException | RejectedExecutionException expected) {
            // A busy server may supply fewer workers than requested.
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException failure) {
            LOG.warn("Full playout worker failed", failure.getCause());
        } finally {
            root.close();
            jobs.forEach(job -> job.cancel(true));
        }
        // Counting visits here would reward moves that lose quickly.
        moves.sort(Comparator.<MCTSNodeNextAction>comparingDouble(m -> root.results.get(m.key).estimate())
                .thenComparingInt(m -> root.results.get(m.key).games()).reversed());
        if (GameStates.analyzing(live) || live instanceof AiAnalysis) {
            List<String> rows = new ArrayList<>();
            for (MCTSNodeNextAction move : moves.subList(0, Math.min(5, moves.size()))) {
                Stats s = root.results.get(move.key);
                rows.add(String.format(Locale.ROOT, "%d. %dW %dD %dL   %d unfinished   %s",
                        rows.size() + 1, s.wins, s.draws, s.losses, s.attempts - s.games(), move.describe(live)));
            }
            if (live instanceof AiAnalysis) {
                ((AiAnalysis) live).evaluated(rows);
            } else {
                int finished = root.results.values().stream().mapToInt(Stats::games).sum();
                String summary = finished + " finished / " + root.attempts + " attempts"
                        + (finished == 0 ? " (random tie break)" : "");
                live.getGameStates().record(live, actor, "Full MC", decision.toString(),
                        String.join("\n", rows) + "\n\n" + summary);
            }
        }
        return moves.get(0);
    }

    private static List<MCTSNodeNextAction> choices(Game game, UUID actor, NextAction action) {
        return MCTSNextActionFactory.choices(action, (MCTSPlayer) game.getPlayer(actor), game);
    }

    static final class Tree {
        private final UUID actor;
        private final long deadline;
        private final MCTSNode tree = new MCTSNode(null);
        private final MCTSExecutor sampler;
        private MCTSNode cursor;
        private boolean rollout;
        private boolean aborted;
        private int remaining;

        Tree(UUID actor, long deadline) {
            this.actor = actor;
            this.deadline = deadline;
            sampler = new MCTSExecutor(actor, this);
        }

        private boolean expired() {
            return Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0;
        }

        void run(Game snapshot, NextAction decision, Root root) {
            Map<String, MCTSNodeNextAction> moves = new HashMap<>();
            for (MCTSNodeNextAction move : choices(snapshot, actor, decision)) {
                moves.put(move.key, move);
            }
            while (!expired()) {
                Stats row = root.reserve();
                if (row == null) {
                    break;
                }
                MCTSNodeNextAction move = moves.get(row.key);
                if (move != null) {
                    double value = play(snapshot, move);
                    root.commit(row, value);
                }
            }
        }

        double play(Game snapshot, MCTSNodeNextAction move) {
            Game sim = sampler.sample(snapshot);
            cursor = tree.child(move.key);
            rollout = cursor.visits() == 0;
            aborted = false;
            remaining = 4096;
            if (!move.apply(sim.getPlayer(actor), sim)) {
                return Double.NaN;
            }
            sim.pause();
            sim.resume();
            if (aborted || expired() || sim.getTotalErrorsCount() != snapshot.getTotalErrorsCount()
                    || !sim.checkIfGameIsOver()) {
                return Double.NaN;
            }
            Player me = sim.getPlayer(actor);
            double result = me.hasWon() ? 1 : sim.getPlayers().values().stream().anyMatch(Player::hasWon) ? 0 : 0.5;
            cursor.backpropagate(result);
            return result;
        }

        boolean decide(MCTSPlayer player, Game sim, NextAction decision) {
            if (expired() || --remaining < 0) {
                aborted = true;
                sim.pause();
                return false;
            }
            List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, sim);
            if (moves.isEmpty()) {
                aborted = true;
                sim.pause();
                return false;
            }
            MCTSNodeNextAction move;
            if (moves.size() == 1) {
                move = moves.get(0);
            } else if (rollout) {
                move = moves.get(ThreadLocalRandom.current().nextInt(moves.size()));
            } else {
                Collections.shuffle(moves);
                move = cursor.select(moves, actor.equals(player.getId()));
                cursor = cursor.child(move.key);
                rollout = cursor.visits() == 0;
            }
            if (move.isPass()) {
                player.pass(sim);
                return false;
            }
            if (!move.apply(player, sim)) {
                aborted = true;
                sim.pause();
                return false;
            }
            return true;
        }
    }
}
