package mage.player.ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Compare root moves in rounds against one common reference (pass or the tactical leader). */
final class AdaptiveSearch {
    static final class Evidence {
        private static final double BASE_NOISE = 0.025;
        int count;
        double mean;
        private double sumSquares;
        private double scale;
        private boolean consistent = true;

        void compare(double score, double baseline) {
            // The evaluator compresses equal material differences near either
            // end of tanh. Its local slope is 1 - tanh(x)^2. Use the less
            // compressed endpoint and keep a floor even at saturation.
            double offset = Math.min(Math.abs(baseline - 0.5), Math.abs(score - 0.5))
                    / MCTSExecutor.SCORE_RANGE;
            scale = Math.max(scale, Math.max(0.2, 1 - offset * offset));
            add(score - baseline);
        }

        void add(double difference) {
            consistent &= difference > 0;
            count++;
            double change = difference - mean;
            mean += change / count;
            sumSquares += change * (difference - mean);
        }

        double error() {
            return count < 2 ? 0.10 : Math.sqrt(Math.max(0, sumSquares) / (count * (count - 1.0)));
        }

        // A conservative decision margin, not a calibrated probability of winning.
        double margin() {
            double floor = count >= 3 && consistent && scale > 0 ? BASE_NOISE * scale : BASE_NOISE;
            return Math.max(floor / Math.sqrt(Math.max(1, count)), error());
        }

        // A productive land drop can win a statistical tie. Do not extend
        // that preference to spending a card, paying life or an observed loss.
        double lead(boolean demonstrated, boolean development) {
            if (development && count >= 2 && mean >= 0) {
                return mean + 0.001;
            }
            return mean - (demonstrated ? 0 : margin() * 0.5);
        }

        boolean inSelectionTie() {
            // Use the measured paired error, capped at the search's ordinary
            // noise scale so a very noisy loss never counts as a close call.
            return count >= 3 && mean >= -Math.min(BASE_NOISE, margin()) && mean <= margin();
        }

        boolean supportsSpending() {
            return count >= 2 && mean > margin();
        }

        boolean convincing() {
            return count >= 3 && mean > margin();
        }
    }

    private final Map<String, Evidence> evidence = new HashMap<>();
    private final MCTSNodeNextAction reference;
    private final List<MCTSNodeNextAction> active;
    private boolean competingTargets;
    private int rounds;
    private int deepest;
    private int pairs;
    private long lastDuration;
    private int lastDepth = 1;

    AdaptiveSearch(List<MCTSNodeNextAction> legal) {
        active = new ArrayList<>(legal);
        reference = legal.get(0);
    }

    void prioritizeTargets() {
        competingTargets = true;
    }

    boolean needsConfirmation(MCTSNodeNextAction move) {
        return competingTargets && move instanceof PriorityNextAction
                && !AiAnalysis.targets(((PriorityNextAction) move).ability()).isEmpty()
                && stats(move).count < 3;
    }

    MCTSNodeNextAction reference() {
        return reference;
    }

    Evidence stats(MCTSNodeNextAction move) {
        return evidence.computeIfAbsent(move.key, key -> new Evidence());
    }

    void record(MCTSNodeNextAction move, double score, double baseline, int depth) {
        stats(move).compare(score, baseline);
        pairs++;
        deepest = Math.max(deepest, depth);
    }

    long surveyBudget(long budget) {
        // Wide priority searches need room for two more pass/leader pairs.
        return active.size() > 10 ? budget / 2 : budget - budget / 3;
    }

    int depth(int maximum, long remaining) {
        if (rounds == 0 || maximum == 1) {
            return 1;
        }
        // Allow a whole comparison at the new horizon. When time runs low,
        // shorten the round instead of sampling just one side of a pair.
        int target = Math.min(maximum, rounds + 1);
        // Spend the deepest simulations on close or noisy decisions.
        if (target > 2 && active.size() == 2) {
            Evidence challenger = stats(active.get(1));
            if (challenger.count >= 2 && Math.abs(challenger.mean) > 0.12 + 2 * challenger.margin()) {
                target = 2;
            }
        }
        // Confirm the front-runners before deepening a wide opening round.
        if (rounds == 1 && (active.size() > 10 || competingTargets)) {
            target = 1;
        }
        long perTurn = Math.max(1, lastDuration / lastDepth);
        return Math.max(1, (int) Math.min(target, remaining / perTurn));
    }

    // Revisit the strongest under-sampled choices even when the survey
    // timed out before reaching the last action. Always re-sample pass.
    List<MCTSNodeNextAction> confirmations() {
        List<MCTSNodeNextAction> result = new ArrayList<>();
        result.add(reference);
        active.stream().skip(1).filter(move -> {
            Evidence e = stats(move);
            return e.count > 0 && e.count < 3 && e.mean > 0;
        }).sorted((a, b) -> Double.compare(stats(b).mean, stats(a).mean))
                .limit(2).forEach(result::add);
        return result;
    }

    List<MCTSNodeNextAction> round() {
        // Keep pass in every paired comparison. After surveying the field,
        // confirm two plausible leaders before another full-width round.
        if (active.size() > 4 && rounds % 3 != 0) {
            List<MCTSNodeNextAction> leaders = confirmations();
            if (leaders.size() > 1) {
                return leaders;
            }
            if (active.stream().skip(1).anyMatch(move -> stats(move).count == 0)) {
                return new ArrayList<>(active);
            }
            List<MCTSNodeNextAction> focus = new ArrayList<>();
            focus.add(reference);
            for (int i = 1; i < active.size() && focus.size() < 3; i++) {
                MCTSNodeNextAction move = active.get(i);
                Evidence e = stats(move);
                if (e.count < 3 && e.mean + e.margin() >= 0) {
                    focus.add(move);
                }
            }
            if (focus.size() > 1) {
                return focus;
            }
        }
        return new ArrayList<>(active);
    }

    void finish(long duration, int depth) {
        lastDuration = duration;
        lastDepth = depth;
        rounds++;
        if (active.size() <= 2) {
            return;
        }
        active.subList(1, active.size()).sort((a, b) -> {
            Evidence left = stats(a), right = stats(b);
            // Finish interrupted surveys before resampling the same prefix.
            if ((left.count == 0) != (right.count == 0)) {
                return left.count == 0 ? -1 : 1;
            }
            return Double.compare(right.mean, left.mean);
        });
        if (rounds < (competingTargets ? 3 : 2)) {
            return;
        }
        if (stats(active.get(1)).count == 0) {
            return;
        }
        Evidence best = stats(active.get(1));
        double floor = Math.max(0, best.mean - best.margin()) - 0.04;
        // Keep a challenger even if passing is ahead. An initially expensive
        // setup may only recover its cost on the next turn.
        active.subList(2, active.size()).removeIf(move -> {
            Evidence e = stats(move);
            return e.count >= 2 && e.mean + e.margin() < floor
                    || e.count >= 3 && e.mean + 2 * e.margin() < Math.max(0, best.mean - 2 * best.margin());
        });
    }

    // Consider the runner-up as well as pass. A large gain over pass alone
    // says nothing about two equally strong plays.
    boolean settled() {
        if (rounds < 3 || active.size() < 2) {
            return false;
        }
        // Exact ties across several independently sampled worlds do not
        // justify spending the remainder of the turn budget.
        if (rounds >= 5 && active.subList(1, active.size()).stream().allMatch(move -> {
            Evidence e = stats(move);
            return e.count >= 5 && e.mean == 0 && e.error() == 0;
        })) {
            return true;
        }
        double lower = 0;
        double upper = Double.NEGATIVE_INFINITY;
        Evidence leader = null;
        for (int i = 1; i < active.size(); i++) {
            Evidence e = stats(active.get(i));
            if (e.count < 3) {
                return false;
            }
            if (e.mean - 2 * e.margin() > lower) {
                lower = e.mean - 2 * e.margin();
                leader = e;
            }
        }
        if (leader != null) {
            upper = 0;
        }
        for (int i = 1; i < active.size(); i++) {
            Evidence e = stats(active.get(i));
            if (e != leader) {
                upper = Math.max(upper, e.mean + 2 * e.margin());
            }
        }
        return lower - upper > 0.04;
    }

    boolean needsReserve() {
        return rounds >= 3 && !settled();
    }

    String summary() {
        return " pairs=" + pairs + " rounds=" + rounds + " pairedDepth=" + deepest;
    }
}
