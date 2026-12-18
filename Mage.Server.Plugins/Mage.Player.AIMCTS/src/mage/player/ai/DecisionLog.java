package mage.player.ai;

import mage.game.Game;
import mage.player.ai.MCTSPlayer.NextAction;
import org.apache.log4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Local diagnostics only. May include cards in the computer player's hand. */
final class DecisionLog {
    private static final Logger LOG = Logger.getLogger(DecisionLog.class);
    private final List<String> notes = new ArrayList<>();
    private final long start = System.nanoTime();
    private final UUID actor;
    private final NextAction decision;
    private int probes;

    DecisionLog(UUID actor, NextAction decision) {
        this.actor = actor;
        this.decision = decision;
    }

    static boolean enabled(Game game) {
        return !game.isSimulation() && !(game instanceof AiAnalysis) && Boolean.getBoolean("xmage.ai.log");
    }

    void probe() {
        probes++;
    }

    void note(Game game, MCTSNodeNextAction move, String reason) {
        if (notes.size() < 12) {
            try {
                notes.add(reason + " / " + move.describe(game));
            } catch (RuntimeException ex) {
                notes.add(reason + " / " + move.key);
            }
        }
    }

    void write(Game game, MCTSNode root, List<MCTSNodeNextAction> options, MCTSNodeNextAction choice, String status) {
        write(game, root, options, choice, status, null);
    }

    void write(Game game, MCTSNode root, List<MCTSNodeNextAction> options, MCTSNodeNextAction choice,
               String status, AdaptiveSearch comparisons) {
        try {
            long elapsed = System.nanoTime() - start;
            List<MCTSNodeNextAction> sorted = new ArrayList<>(options);
            sorted.sort(Comparator.<MCTSNodeNextAction>comparingInt(m -> root.child(m.key).visits())
                    .thenComparingDouble(m -> root.child(m.key).mean()).reversed());
            if (choice != null && sorted.remove(choice)) {
                sorted.add(0, choice);
            }
            StringBuilder text = new StringBuilder(String.format(Locale.ROOT,
                    "%s T%d %s %s [%s] %s %.2fms simulations=%d probes=%d candidates=%d %s%n",
                    Instant.now(), game.getTurnNum(), game.getTurnStepType(), clean(game.getPlayer(actor).getName()),
                    actor.toString().substring(0, 8), decision, elapsed / 1e6, root.visits(), probes, sorted.size(), status));
            int header = text.length();
            text.append("  chose: ").append(choice == null ? "pass / no declaration" : clean(choice.describe(game))).append('\n');
            int rank = 0;
            for (MCTSNodeNextAction option : sorted) {
                MCTSNode node = root.child(option.key);
                if (rank >= 5 || node.visits() == 0) {
                    break;
                }
                String evidence = "";
                if (comparisons != null) {
                    AdaptiveSearch.Evidence e = comparisons.stats(option);
                    evidence = option == comparisons.reference() ? "reference "
                            : String.format(Locale.ROOT, "pairs=%d delta=%+.4f margin=%.4f ", e.count, e.mean, e.margin());
                }
                text.append(String.format(Locale.ROOT, "  %d. mean=%.4f visits=%d %s%s%n",
                        ++rank, node.mean(), node.visits(), evidence, clean(option.describe(game))));
            }
            for (String note : notes) {
                text.append("  review: ").append(clean(note)).append('\n');
            }
            if (mage.game.GameStates.analyzing(game) && (sorted.size() > 1 || !notes.isEmpty()
                    || choice != null && !choice.isPass())) {
                String details = text.substring(header).trim()
                        + String.format(Locale.ROOT, "%n%n%d simulations   %d probes   %.0f ms", root.visits(), probes, elapsed / 1e6);
                game.getGameStates().record(game, actor, "Monte Carlo", decision.toString(), details);
            }
            if (!enabled(game)) {
                return;
            }
            Path dir = Paths.get("ai-decisions");
            Files.createDirectories(dir);
            Files.write(dir.resolve(game.getId() + ".log"), text.toString().getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ex) {
            LOG.warn("Could not record Monte Carlo decision", ex);
        }
    }

    static void execution(Game game, UUID actor, String result) {
        try {
            Path dir = Paths.get("ai-decisions");
            Files.createDirectories(dir);
            String line = "  execution: [" + actor.toString().substring(0, 8) + "] " + clean(result) + System.lineSeparator();
            Files.write(dir.resolve(game.getId() + ".log"), line.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ex) {
            LOG.warn("Could not record Monte Carlo execution", ex);
        }
    }

    private static String clean(String text) {
        return text.replaceAll("<[^>]*>", "").replace('\r', ' ').replace('\n', ' ');
    }
}
