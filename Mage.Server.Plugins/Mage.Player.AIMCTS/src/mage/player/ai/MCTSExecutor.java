package mage.player.ai;

import mage.abilities.effects.common.ReturnToHandTargetEffect;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.player.ai.MCTSPlayer.NextAction;
import mage.players.Player;
import java.util.Random;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * One bounded open-loop search per live decision. A playout runs on the
 * calling thread, so no cancelled tasks can mutate a tree after selection.
 */
final class MCTSExecutor {
    private static final int MAX_DECISIONS = 64;
    private final UUID actor;
    private final int iterations;
    private final StrategicPlan plan;
    private int actions;
    private int furthest;
    private final Map<String, String> examples = new HashMap<>();
    private List<String> line;
    private final Map<String, Integer> horizons = new HashMap<>();
    private long budget;
    private long ceiling;
    private long available;
    private long complexityReserve;
    private long ordinaryLimit;
    private long extra;
    private int focusedRounds;
    private final java.util.Set<String> lowRisk = new java.util.HashSet<>();

    MCTSExecutor withComplexityReserve(long nanos) {
        complexityReserve = nanos;
        return this;
    }

    static long extraAllowance(int choices, int permanents, int stack, long base, long reserve) {
        if (choices <= 2 || reserve <= 0) {
            return 0;
        }
        int level = choices >= 16 ? 3 : choices >= 8 ? 2 : choices >= 5 ? 1 : 0;
        if (permanents >= 14 || stack >= 2) {
            level++;
        }
        return Math.min(reserve, base * Math.min(3, level) / 3);
    }

    long extraUsed(long elapsed) {
        return Math.min(extra, Math.max(0, elapsed - ordinaryLimit));
    }

    void verifiedGain(PriorityNextAction move) {
        lowRisk.add(move.key);
    }
    private double rootOffset;
    private boolean shortComparison;
    private boolean surveying;
    private boolean awaitingPair;
    private int resolutionDepth = -1;
    private Game forecastWorld;
    private boolean forecasting;
    private boolean reachedWindow;
    private int forecastSteps;


    // Lend part of the verification reserve to the first pair only. Once
    // evidence exists, further sampling must leave the full reserve intact.
    static long surveyBudget(long limit, boolean awaitingPair) {
        return awaitingPair ? limit - (limit / 5) * 2 : limit / 2;
    }

    private boolean verifying;
    private boolean terminal;
    private int confirmations;
    private String winningAttack;
    PriorityNextAction winningSetup;
    private boolean stoppedEarly;
    private boolean extended;

    MCTSExecutor withReserve(long remaining) {
        available = remaining;
        ceiling = Math.min(remaining, budget + budget / 2);
        return this;
    }
    private final MCTSNode root = new MCTSNode(null);
    private MCTSNode cursor;
    private long start;
    private int decisions;
    private int firstTurn;
    private boolean rollout;
    private boolean interrupted;
    private boolean quick;
    private int turnLimit;
    private Random random;
    private AdaptiveSearch adaptive;
    private ManaDevelopment development;
    private final java.util.Set<String> productive = new java.util.HashSet<>();
    private final java.util.Set<String> riskyDevelopment = new java.util.HashSet<>();
    private final java.util.Set<String> reviewed = new java.util.HashSet<>();

    void checked(PriorityNextAction move) {
        reviewed.add(move.key);
    }

    private final java.util.Set<String> selections = new java.util.HashSet<>();

    void selection(PriorityNextAction move) {
        selections.add(move.key);
    }

    private final java.util.Set<String> uncertain = new java.util.HashSet<>();

    void requireEvidence(PriorityNextAction move) {
        uncertain.add(move.key);
    }

    private CombatProbe probe;
    private Counterattack counterattack;
    private final Map<String, Double> exposure = new HashMap<>();

    private final Map<String, MCTSNodeNextAction> survival = new HashMap<>();

    void survival(MCTSNodeNextAction loss, MCTSNodeNextAction save) {
        survival.put(loss.key, save);
    }

    void defensiveCost(MCTSNodeNextAction move, double cost) {
        exposure.put(move.key, cost);
    }

    double counterScore(Game next, UUID rival, List<MCTSNodeNextAction> attacks, long started, long limit) {
        probe = new CombatProbe(this, rival, next, started, limit);
        try {
            return probe.counterScore(attacks);
        } finally {
            probe = null;
        }
    }
    private DecisionLog log;
    private MaterialReview review;
    private String plannedAttack;
    private String rolloutAttack;
    private final java.util.Set<String> finishingCandidates = new java.util.HashSet<>();

    void considerFinish(PriorityNextAction move, Game resolved) {
        if (!resolved.getStack().isEmpty() || !actor.equals(resolved.getActivePlayerId())
                || !resolved.getTurnStepType().isBefore(mage.constants.PhaseStep.DECLARE_ATTACKERS)
                || resolved.getOpponents(actor, true).size() != 1) {
            return;
        }
        int pressure = resolved.getBattlefield().getAllActivePermanents(actor).stream()
                .filter(p -> p.isCreature(resolved) && !p.isTapped())
                .mapToInt(p -> Math.max(0, p.getPower().getValue())).sum();
        if (pressure >= resolved.getPlayer(resolved.getOpponents(actor, true).iterator().next()).getLife()) {
            finishingCandidates.add(move.key);
        }
    }

    private final Map<String, Double> immediate = new HashMap<>();
    private final java.util.Set<String> deployments = new java.util.HashSet<>();

    void recordDeployment(PriorityNextAction move) {
        deployments.add(move.key);
    }

    // A resolved gain can waive the fixed margin, never the measured
    // uncertainty. Do not add its value twice to the rollout score.
    boolean confirmedDeployment(MCTSNodeNextAction move, AdaptiveSearch.Evidence evidence) {
        return deployments.contains(move.key) && evidence.count >= 3 && evidence.mean > evidence.error();
    }
    private List<MCTSNodeNextAction> candidates = new ArrayList<>();
    private String defensiveReply;
    private final Map<String, String> replies = new HashMap<>();
    private final Map<String, String> continuations = new HashMap<>();

    void remember(PriorityNextAction move, String attack) {
        continuations.put(move.key, attack);
    }

    String tryAttack(Game game, long started, long allowance, UUID required) {
        List<MCTSNodeNextAction> attacks = SelectAttackersNextAction.choices((MCTSPlayer) game.getPlayer(actor), game);
        attacks.sort(java.util.Comparator.comparingInt(m -> ((SelectAttackersNextAction) m).size()));
        if (attacks.size() <= 1) {
            return null;
        }
        probe = new CombatProbe(this, actor, game, started, allowance);
        try {
            probe.screen(attacks, new HashMap<>());
            return probe.bestAttack(attacks, required);
        } finally {
            probe = null;
        }
    }

    void gain(PriorityNextAction move, double delta) {
        immediate.put(move.key, delta);
    }

    void note(Game game, MCTSNodeNextAction move, String reason) {
        if (log != null) {
            log.note(game, move, reason);
        }
    }

    void countProbe() {
        if (log != null) {
            log.probe();
        }
    }

    MCTSExecutor(UUID actor, int skill) {
        this(actor, skill, null, Long.MAX_VALUE);
    }

    MCTSExecutor(UUID actor, int skill, StrategicPlan plan, long nanos) {
        this.actor = actor;
        this.plan = plan;
        iterations = (8 + 6 * skill) * (plan == null ? 1 : plan.turns);
        budget = plan == null ? TimeUnit.MILLISECONDS.toNanos(300L + 200L * skill) : nanos;
    }

    UUID actorId() {
        return actor;
    }

    // The projection and its replies share an absolute time allowance.
    // A wide survey still needs a reference and at least one challenger.
    static long followUpLimit(long budget, int choices) {
        return choices > 10 ? budget / 2 : budget;
    }

    static long nestedLimit(long budget, long elapsed) {
        return Math.min(budget, elapsed + Math.max(0, budget - elapsed) / 8);
    }

    static int comparisonDepth(int depth, long elapsed, long budget) {
        return depth > 2 || elapsed >= budget / 4 ? depth : -1;
    }

    private boolean expired() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - start >= (surveying ? surveyBudget(budget, awaitingPair) : budget);
    }

    MCTSNodeNextAction search(Game live, NextAction decision) {
        return search(live, decision, null);
    }

    MCTSNodeNextAction search(Game live, NextAction decision, String intent) {
        plannedAttack = intent;
        log = DecisionLog.enabled(live) || mage.game.GameStates.analyzing(live)
                ? new DecisionLog(actor, decision) : null;
        MCTSNodeNextAction selected = null;
        String status = "error";
        try {
            selected = run(live, decision);
            surveying = false;
            if (selected instanceof PriorityNextAction && !selected.isPass()) {
                selected = validateCommitment(live, (PriorityNextAction) selected);
                if (selected instanceof PriorityNextAction && !selected.isPass()
                        && selected != winningSetup && !continuations.containsKey(selected.key) && !expired()) {
                    PriorityNextAction pass = new PriorityNextAction(actor, new mage.abilities.common.PassAbility());
                    if (avoidableLoss(forecastWorld, selected, pass)) {
                        note(live, selected, "terminal loss before next main phase avoided by passing");
                        selected = pass;
                    }
                }
            }
            if (selected != null && continuations.containsKey(selected.key)) {
                ((PriorityNextAction) selected).plannedAttack = continuations.get(selected.key);
            }
            status = stoppedEarly ? "clear" : expired() ? "deadline" : root.visits() == 0 ? "forced/filtered" : "searched";
            return selected;
        } finally {
            if (log != null) {
                log.write(live, root, candidates, selected, status + (extended ? " extended" : "")
                        + (extra > 0 ? " extraMs=" + TimeUnit.NANOSECONDS.toMillis(extra)
                        + " focusedRounds=" + focusedRounds : "")
                        + (confirmations > 0 ? " verificationRuns=" + confirmations : "")
                        + (adaptive == null ? "" : adaptive.summary()), adaptive);
            }
        }
    }

    // A wide search may have consumed the review budget before reaching
    // the selected action. Check only this finalist on a fresh sample.
    private MCTSNodeNextAction validateCommitment(Game live, PriorityNextAction move) {
        boolean early = live.getTurnStepType() == mage.constants.PhaseStep.UPKEEP
                && actor.equals(live.getActivePlayerId()) && live.getStack().isEmpty();
        boolean risk = !reviewed.contains(move.key) && (move.spendsResources()
                || AiAnalysis.targets(move.ability()).stream().map(live::getPermanent)
                .anyMatch(p -> p != null && actor.equals(p.getControllerId())));
        if (!early && !risk) {
            return move;
        }
        Game initial = sample(live);
        review = new MaterialReview(this, initial, actor, start,
                Math.min(budget, System.nanoTime() - start + TimeUnit.MILLISECONDS.toNanos(100)));
        try {
            if (risk && review.hold(move)) {
                return new PriorityNextAction(actor, new mage.abilities.common.PassAbility());
            }
            if (early && review.canWait(move)) {
                note(live, move, "retain the same option after drawing");
                return new PriorityNextAction(actor, new mage.abilities.common.PassAbility());
            }
            return move;
        } finally {
            review = null;
        }
    }

    private MCTSNodeNextAction findFinish(Game game, List<MCTSNodeNextAction> attacks) {
        return findFinish(game, attacks, budget / 6);
    }

    private MCTSNodeNextAction findFinish(Game game, List<MCTSNodeNextAction> attacks, long limit) {
        if (!game.getCombat().getGroups().isEmpty() || game.getOpponents(actor, true).size() != 1) {
            return null;
        }
        probe = new CombatProbe(this, actor, game, start, limit);
        try {
            return probe.findFinish(attacks);
        } finally {
            probe = null;
        }
    }

    private MCTSNodeNextAction run(Game live, NextAction decision) {
        start = System.nanoTime();
        firstTurn = live.getTurnNum();
        Game initial = sample(live);
        forecastWorld = initial;
        MCTSPlayer player = (MCTSPlayer) initial.getPlayer(actor);
        rootOffset = offsetFor(balance(initial, player));
        List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, initial);
        if (decision == NextAction.PRIORITY) {
            java.util.Set<String> seen = new java.util.HashSet<>();
            moves.removeIf(move -> !seen.add(move.key));
            if (plan == null || plan.resources) {
                ManaDevelopment.entryChoices(initial, actor, moves, () -> expired()
                        || System.nanoTime() - start > budget / 6);
            }
        }
        if (moves.size() >= 12 && available > budget) {
            // Leave time for combat and later priority windows.
            ceiling = Math.max(ceiling, Math.min(available / 2, budget * 2));
            budget = ceiling;
            extended = true;
        }
        if (plan != null && complexityReserve > 0) {
            long base = TimeUnit.SECONDS.toNanos(plan.seconds);
            extra = extraAllowance(moves.size(), initial.getBattlefield().getAllPermanents().size(),
                    initial.getStack().size(), base, complexityReserve);
            if (extra > 0) {
                ordinaryLimit = Math.max(budget, ceiling);
                budget = ceiling = ordinaryLimit + extra;
                extended = true;
            }
        }
        if (log != null) {
            candidates = new ArrayList<>(moves);
        }
        if (decision == NextAction.PRIORITY) {
            moves.removeIf(move -> {
                if (((PriorityNextAction) move).shouldHold(initial)) {
                    note(initial, move, "hold temporary trick");
                    return true;
                }
                return false;
            });
        }
        if (decision == NextAction.PRIORITY && !initial.getStack().isEmpty()
                && actor.equals(initial.getStack().peek().getControllerId())) {
            review = new MaterialReview(this, initial, actor, start, budget / 4);
            try {
                for (MCTSNodeNextAction option : moves) {
                    if (option.isPass()) {
                        review.compareAnswers((PriorityNextAction) option);
                        break;
                    }
                }
            } finally {
                review = null;
            }
        }
        if (moves.size() > 1 && decision == NextAction.PRIORITY) {
            // Passing may also finish a pending resolution. Play it out
            // before spending anything to establish an already winning line.
            boolean checkFollowUp = actor.equals(initial.getActivePlayerId())
                    && initial.getTurnStepType().isBefore(mage.constants.PhaseStep.DECLARE_ATTACKERS)
                    && initial.getOpponents(actor, true).size() == 1;
            // Check for an existing finish before paying for another action.
            // This line assumes priority passes. Recompute it at declaration
            // so an intervening response can change the actual attackers.
            if (checkFollowUp && initial.getBattlefield().getAllActivePermanents(actor).stream()
                    .filter(p -> p.isCreature(initial) && !p.isTapped())
                    .mapToInt(p -> Math.max(0, p.getPower().getValue())).sum()
                    >= initial.getPlayer(initial.getOpponents(actor, true).iterator().next()).getLife()) {
                review = new MaterialReview(this, initial, actor, start, budget / 6);
                Game combatState;
                try {
                    combatState = review.toAttackers(null);
                } finally {
                    review = null;
                }
                if (combatState != null && findFinish(combatState, SelectAttackersNextAction.choices(
                        (MCTSPlayer) combatState.getPlayer(actor), combatState)) != null) {
                    for (MCTSNodeNextAction option : moves) {
                        if (option.isPass()) {
                            note(initial, option, "winning line if priority passes");
                            return option;
                        }
                    }
                }
            }
            reviewPriority(initial, moves, start, budget / 4);
            if (winningSetup != null && moves.contains(winningSetup)) {
                note(initial, winningSetup, "winning continuation in resolution review");
                return winningSetup;
            }
            if (checkFollowUp) {
                // Replay a material improvement through the same declaration
                // window. Never substitute a rollout's cooperative reply.
                long finishLimit = followUpLimit(budget / 3, moves.size());
                for (MCTSNodeNextAction move : moves) {
                    if (System.nanoTime() - start >= finishLimit) {
                        break;
                    }
                    if (move.isPass() || !finishingCandidates.contains(move.key)) {
                        continue;
                    }
                    review = new MaterialReview(this, initial, actor, start, finishLimit);
                    Game state;
                    try {
                        state = review.toAttackers((PriorityNextAction) move);
                    } finally {
                        review = null;
                    }
                    if (state == null) {
                        continue;
                    }
                    MCTSNodeNextAction attack = findFinish(state, SelectAttackersNextAction.choices(
                            (MCTSPlayer) state.getPlayer(actor), state), finishLimit);
                    if (attack != null) {
                        remember((PriorityNextAction) move, attack.key);
                        note(initial, move, "winning continuation in combat review");
                        return move;
                    }
                }
            }
        }
        if (moves.size() <= 1) {
            return moves.isEmpty() ? null : moves.get(0);
        }
        CombatProbe combat = null;
        if (decision != NextAction.PRIORITY && live.getOpponents(actor, true).size() == 1) {
            if (decision == NextAction.SELECT_ATTACKERS) {
                // A continuation may have taken longer to verify than the normal
                // declaration screen allows. Recheck it against the live replies.
                MCTSNodeNextAction lethal = null;
                if (plannedAttack != null) {
                    for (MCTSNodeNextAction move : moves) {
                        if (plannedAttack.equals(move.key)) {
                            lethal = findFinish(initial, java.util.Collections.singletonList(move), budget * 2 / 3);
                            break;
                        }
                    }
                }
                if (lethal == null) {
                    lethal = findFinish(initial, moves);
                }
                if (lethal != null) {
                    note(initial, lethal, "winning line in combat simulations");
                    return lethal;
                }
            }
            probe = new CombatProbe(this, actor, initial, start, budget / 3);
            combat = probe;
            try {
                if (decision == NextAction.SELECT_ATTACKERS) {
                    moves.sort(java.util.Comparator.comparingInt(m -> ((SelectAttackersNextAction) m).size()));
                    probe.screen(moves, replies);
                    probe.prioritize(moves);
                    if (plannedAttack != null && probe.improved(plannedAttack)) {
                        moves.sort(java.util.Comparator.comparing(m -> !m.key.equals(plannedAttack)));
                    }
                } else {
                    probe.defend(moves);
                }
            } finally {
                probe = null;
            }
        }
        if (initial.getOpponents(actor, true).size() == 1 && moves.size() > 1) {
            counterattack = new Counterattack(this, initial, actor, start, decision == NextAction.PRIORITY ? budget / 3 : budget / 2);
            try {
                counterattack.screen(moves, decision);
            } finally {
                counterattack = null;
            }
        }
        // Measure pass before risking a scarce resource, even under a short deadline.
        if (decision == NextAction.PRIORITY) {
            // Review groups in-play actions together. Restore coverage across
            // sources before spending the first round on target variants.
            if (moves.size() > 4) {
                SearchOrder.distinctFirst(moves, move -> ((PriorityNextAction) move).ability().getSourceId());
            }
            moves.sort(java.util.Comparator.comparing(MCTSNodeNextAction::isPass).reversed());
        }
        preferIntent(player, moves);
        if (moves.size() == 1) {
            return moves.get(0);
        }
        adaptive = new AdaptiveSearch(moves);
        if (decision == NextAction.PRIORITY && (plan == null || plan.resources)) {
            development = new ManaDevelopment(initial, player);
        }
        // An irreversible choice among targets needs independent comparisons.
        // Spend the extra samples on breadth before extending the horizon.
        int attemptLimit = iterations;
        if (decision == NextAction.PRIORITY && moves.stream()
                .flatMap(m -> AiAnalysis.targets(((PriorityNextAction) m).ability()).stream())
                .distinct().limit(2).count() == 2) {
            adaptive.prioritizeTargets();
            attemptLimit = Math.max(iterations, Math.min(3 * moves.size(), 2 * iterations));
            if (available > budget) {
                ceiling = Math.max(ceiling, Math.min(available / 2, budget + budget / 2));
                budget = ceiling;
                extended = true;
            }
        }
        // Retain a reserve for contested positions, including responses on
        // the opponent's turn. Forced decisions never draw on it.
        if (ceiling > budget && (combat != null || moves.size() > 3
                || !live.getStack().isEmpty() || !continuations.isEmpty()
                || moves.stream().anyMatch(MCTSExecutor::costly))) {
            budget = ceiling;
            extended = true;
        }
        if (extra > 0) {
            attemptLimit = Math.max(attemptLimit, Math.max(iterations * 2, moves.size() * 3 + 6));
        }
        int attempts = 0;
        long surveyLimit = decision == NextAction.PRIORITY
                ? adaptive.surveyBudget(budget) : budget - budget / 3;
        boolean reserveComparisons = moves.size() > 4;
        if (reserveComparisons && decision == NextAction.PRIORITY) {
            // Include preprocessing in the clock and reserve time for
            // repeating the best sampled alternatives on fresh worlds.
            long elapsed = System.nanoTime() - start;
            surveyLimit = Math.min(surveyLimit, elapsed + Math.max(0, budget - elapsed) / 3);
        }
        surveying = plan == null && decision == NextAction.PRIORITY;
        awaitingPair = true;
        while (attempts < attemptLimit && !expired()) {
            long roundStart = System.nanoTime();
            boolean focus = reserveComparisons && attempts > 0
                    && (roundStart - start >= surveyLimit || attempts >= attemptLimit - 6);
            List<MCTSNodeNextAction> round = focus ? adaptive.confirmations() : adaptive.round();
            if (focus && round.size() == 1) {
                reserveComparisons = false;
                focus = false;
                round = adaptive.round();
            }
            if (focus) {
                focusedRounds++;
            }
            int maximum = plan == null ? 1 : plan.turns;
            if (extra > 0 && maximum == 3) {
                maximum++;
            }
            turnLimit = focus ? 1 : adaptive.depth(maximum, budget - (roundStart - start));
            // Recheck wide surveys at the same shallow horizon. Replaying
            // every subsequent priority choice can exhaust the reserve on
            // pass alone. Still sample a fresh world for each comparison.
            quick = attempts == 0 || (focus && decision == NextAction.PRIORITY);
            shortComparison = quick && decision == NextAction.PRIORITY && moves.size() > 10;
            // Under pressure compare at the next resolution boundary, before
            // a long queue of unrelated triggers or combat consumes the pair.
            resolutionDepth = quick && decision == NextAction.PRIORITY
                    ? comparisonDepth(initial.getStack().size(), System.nanoTime() - start, budget) : -1;
            Game world = attempts == 0 ? initial : sample(live);
            long seed = java.util.concurrent.ThreadLocalRandom.current().nextLong();
            double baseline = Double.NaN;
            int completed = 0;
            for (MCTSNodeNextAction move : round) {
                if (!focus && reserveComparisons && completed > 0
                        && (System.nanoTime() - start >= surveyLimit || attempts >= attemptLimit - 6)
                        && adaptive.confirmations().size() > 1) {
                    break;
                }
                if (expired() || attempts >= attemptLimit) {
                    break;
                }
                attempts++;
                // Every branch starts from a fresh copy of this round's hidden
                // cards. Share rollout draws, never a mutable game or player.
                random = new Random(seed);
                // The last branch owns this disposable sampled world. No other
                // branch can observe its mutations. Keep the initial probe intact.
                Game sim = !quick && move == round.get(round.size() - 1) ? world : world.createSimulationForAI();
                if (sim != world) {
                    sim.setGameOptions(world.getOptions().copy());
                }
                double value = simulate(live, decision, combat, move, sim);
                if (move == adaptive.reference()) {
                    baseline = value;
                    if (Double.isNaN(value)) {
                        break;
                    }
                } else if (!Double.isNaN(value)) {
                    awaitingPair = false;
                    adaptive.record(move, value, baseline, turnLimit);
                    if (terminal && decision == NextAction.PRIORITY && baseline < 1
                            && live.getOpponents(actor, true).size() == 1
                            && confirmations < 6 && attempts + 4 <= attemptLimit && !expired()) {
                        int before = confirmations;
                        boolean won = verifyFinish(live, move);
                        attempts += 2 * (confirmations - before);
                        if (won) {
                            note(live, move, "terminal win confirmed on fresh paired samples");
                            if (winningAttack != null) {
                                continuations.put(move.key, winningAttack);
                            }
                            stoppedEarly = true;
                            return move;
                        }
                    }
                    completed++;
                }
            }
            if (completed == 0) {
                break;
            }
            adaptive.finish(System.nanoTime() - roundStart, turnLimit);
            if (adaptive.settled()) {
                stoppedEarly = true;
                break;
            }
            if (ceiling > budget && adaptive.needsReserve()) {
                budget = ceiling;
                extended = true;
            }
        }
        boolean timedOut = expired();
        surveying = false;
        MCTSNodeNextAction selected = choose(moves, combat, live, timedOut);

        if (decision == NextAction.SELECT_ATTACKERS && selected != null && combat != null
                && ((SelectAttackersNextAction) selected).size() == 0) {
            // A prior pump is not a command to attack. Recheck legality, blocks
            // and the current search before carrying out the projected attack.
            for (MCTSNodeNextAction move : moves) {
                if (move.key.equals(plannedAttack) && combat.improved(move.key)
                        && root.child(move.key).visits() > 0
                        && root.child(move.key).mean() + 0.025 >= root.child(selected.key).mean()) {
                    selected = move;
                    note(live, move, "revalidated attack after boost");
                    break;
                }
            }
        }
        if (selected != null && survival.containsKey(selected.key) && root.child(selected.key).mean() < 1) {
            selected = survival.get(selected.key);
            note(live, selected, "prefer verified survival over uncertain rollout");
        }
        if (live instanceof AiAnalysis && selected != null && root.child(selected.key).visits() > 0) {
            MCTSNodeNextAction choice = selected;
            if (examples.containsKey(choice.key)) {
                ((ComputerPlayer) live.getPlayer(actor)).projection("Sample continuation / " + examples.get(choice.key));
            }
            List<String> rows = new ArrayList<>();
            while (selected != null && rows.size() < 5) {
                MCTSNode node = root.child(selected.key);
                rows.add(String.format(java.util.Locale.ROOT, "%.3f mean / %d visits   %s",
                        node.mean(), node.visits(), (plan == null ? "" : "T+" + (horizons.get(selected.key) - 1) + "   ")
                                + selected.describe(live)));
                moves.remove(selected);
                selected = root.best(moves);
            }
            ((AiAnalysis) live).evaluated(rows);
            return choice;
        }
        return selected;
    }

    boolean verifiedFallback(MCTSNodeNextAction move, Game game) {
        return lowRisk.contains(move.key) && !costly(move)
                && !uncertain.contains(move.key) && !exposure.containsKey(move.key)
                && !survival.containsKey(move.key) && !riskyDevelopment.contains(move.key)
                && move instanceof PriorityNextAction
                && !((PriorityNextAction) move).usesRivalPermanent(actor, game);
    }

    static String comparisonFailure(boolean timedOut) {
        return timedOut ? "deadline before first comparison" : "no completed alternative to compare";
    }

    private MCTSNodeNextAction choose(List<MCTSNodeNextAction> moves, CombatProbe combat, Game game, boolean timedOut) {
        MCTSNodeNextAction best = adaptive.reference();
        if (best.isPass() && moves.stream().noneMatch(move -> adaptive.stats(move).count > 0)) {
            for (MCTSNodeNextAction move : moves) {
                if (verifiedFallback(move, game)) {
                    note(game, move, "independent resolution confirmed progress before deadline");
                    return move;
                }
            }
            note(game, best, comparisonFailure(timedOut));
            return best;
        }
        if (root.child(best.key).visits() == 0) {
            return combat == null || game instanceof AiAnalysis ? null : best;
        }
        double lead = 0;
        for (MCTSNodeNextAction move : moves) {
            if (move == adaptive.reference()) {
                continue;
            }
            AdaptiveSearch.Evidence e = adaptive.stats(move);
            boolean developing = productive.contains(move.key) && !riskyDevelopment.contains(move.key);
            boolean freeGain = lowRisk.contains(move.key) && adaptive.reference().isPass() && !costly(move);
            if (selections.contains(move.key) && adaptive.reference().isPass() && !costly(move)
                    && !exposure.containsKey(move.key) && !survival.containsKey(move.key)
                    && e.inSelectionTie() && lead == 0) {
                // Any supported gain still beats this tie-break.
                best = move;
                note(game, move, "verified selection within paired uncertainty");
                continue;
            }
            if (e.count == 0 || e.mean < 0 || e.mean == 0 && !developing && !freeGain) {
                continue;
            }
            if (uncertain.contains(move.key) && (!e.convincing() || e.mean < 0.04)) {
                note(game, move, "no visible effect and no reliable follow-up");
                continue;
            }
            boolean demonstrated = immediate.containsKey(move.key) || continuations.containsKey(move.key)
                    || confirmedDeployment(move, e)
                    || root.child(move.key).mean() == 1 && e.count >= 3;
            boolean risky = costly(move) || riskyDevelopment.contains(move.key) || move instanceof PriorityNextAction
                    && ((PriorityNextAction) move).usesRivalPermanent(actor, game);
            boolean land = move instanceof PriorityNextAction
                    && ((PriorityNextAction) move).ability() instanceof mage.abilities.PlayLandAbility;
            boolean verified = !risky && lowRisk.contains(move.key) && (e.mean > 0 || freeGain);
            if (!verified && (risky || !land) && (e.count < (risky ? 3 : 2) || adaptive.needsConfirmation(move))) {
                note(game, move, "too few paired samples");
                continue;
            }
            if (!verified && !land && !demonstrated && move instanceof PriorityNextAction && !e.supportsSpending()) {
                note(game, move, "gain within sampling uncertainty");
                continue;
            }
            if (!demonstrated && (risky || combat != null && combat.preferred(adaptive.reference(), move))
                    && !e.convincing()) {
                note(game, move, "insufficient paired evidence");
                continue;
            }
            double score = e.lead(demonstrated || verified
                    || (developing && !risky && e.mean > 0 && adaptive.reference().isPass()),
                    (developing || freeGain) && !risky);
            if (score > lead) {
                lead = score;
                best = move;
            }
        }
        return best;
    }

    // Preserve the normal evidence threshold, but sample a possible finish
    // immediately. No random follow-up spells or cooperative blocking.
    private boolean verifyFinish(Game live, MCTSNodeNextAction move) {
        boolean previousQuick = quick;
        int previousLimit = turnLimit;
        verifying = quick = true;
        turnLimit = 1;
        winningAttack = null;
        try {
            for (int repeat = 0; repeat < 2; repeat++) {
                if (expired()) {
                    return false;
                }
                confirmations++;
                Game world = sample(live);
                Game pass = world.createSimulationForAI();
                pass.setGameOptions(world.getOptions().copy());
                double baseline = simulate(live, NextAction.PRIORITY, null, adaptive.reference(), pass);
                if (Double.isNaN(baseline) || baseline == 1 || expired()) {
                    return false;
                }
                double value = simulate(live, NextAction.PRIORITY, null, move, world);
                if (Double.isNaN(value)) {
                    return false;
                }
                adaptive.record(move, value, baseline, 1);
                if (!terminal || value != 1) {
                    return false;
                }
            }
            return adaptive.stats(move).count >= 3;
        } finally {
            verifying = false;
            quick = previousQuick;
            turnLimit = previousLimit;
        }
    }

    private double simulate(Game live, NextAction decision, CombatProbe combat,
                            MCTSNodeNextAction move, Game sim) {
        interrupted = false;
        terminal = false;
        rolloutAttack = continuations.get(move.key);
        defensiveReply = replies.get(move.key);
        cursor = root.child(move.key);
        rollout = cursor.visits() == 0;
        decisions = 0;
        actions = decision == NextAction.PRIORITY && !move.isPass() ? 1 : 0;
        furthest = 1;
        line = plan != null && live instanceof AiAnalysis ? new ArrayList<>() : null;
        Player current = sim.getPlayer(actor);
        if (!move.apply(current, sim)) {
            return Double.NaN;
        }
        double coverage = decision == NextAction.PRIORITY && !move.isPass()
                ? lostCoverage(live, sim, actor) : 0;
        boolean land = move instanceof PriorityNextAction
                && ((PriorityNextAction) move).ability() instanceof mage.abilities.PlayLandAbility;
        double progress = 0;
        double response = 0;
        if (development != null && !move.isPass()) {
            if (land) {
                progress = development.progress(sim);
                if (current.getLife() < live.getPlayer(actor).getLife()
                        || current.getHand().size() + 1 < live.getPlayer(actor).getHand().size()
                        || sim.getBattlefield().getAllActivePermanents(actor).size()
                        <= live.getBattlefield().getAllActivePermanents(actor).size()) {
                    riskyDevelopment.add(move.key);
                } else if (progress > 0) {
                    productive.add(move.key);
                }
            } else {
                response = development.responseCost(sim);
            }
        }
        boolean paidLife = costly(move) && current.getLife() < live.getPlayer(actor).getLife();
        if (paidLife && current.getLife() <= 0) {
            return Double.NaN;
        }
        boolean critical = paidLife && current.getLife() <= 3;
        if (decision == NextAction.SELECT_BLOCKERS
                && !CombatProbe.validBlocks(sim, current)) {
            return Double.NaN;
        }
        // The live callback is already inside the step. Resume after the
        // declaration instead of running the beginning of combat twice.
        sim.pause();
        sim.resume();
        if (interrupted || sim.getTotalErrorsCount() != live.getTotalErrorsCount()) {
            return Double.NaN;
        }
        terminal = sim.getPlayer(actor).hasWon() && sim.getTurnNum() == firstTurn;
        double reward = evaluate(sim);
        if (combat != null) {
            reward = combat.adjust(move, reward);
        } else if (reward > 0 && reward < 1) {
            // Give a small preference to a verified gain now over relying
            // on a future opportunity to make the same play.
            // Use the first, pass-only rollout to credit resolved ramp and
            // fixing without attributing later unrelated land drops to it.
            if (development != null && quick && !land && !move.isPass()) {
                progress = development.progress(sim);
            }
            reward = Math.max(0.001, Math.min(0.99, reward - coverage + progress - response
                    + Math.min(0.02, 0.005 * immediate.getOrDefault(move.key, 0.0))));
        }
        if (plan != null) {
            horizons.merge(move.key, furthest, Math::max);
            if (line != null) {
                recordChoice((ComputerPlayer) sim.getPlayer(actor));
                if (!line.isEmpty()) {
                    examples.putIfAbsent(move.key, String.join(" -> ", line));
                }
            }
        }
        if (reward > 0 && reward < 1 && exposure.containsKey(move.key)) {
            reward = Math.max(0.001, reward - exposure.get(move.key));
        }
        // Require a demonstrated win to spend the last few points of life.
        double value = critical && reward < 1 ? 0 : reward;
        cursor.backpropagate(value);
        return value;
    }

    private static boolean costly(MCTSNodeNextAction move) {
        return move instanceof PriorityNextAction && ((PriorityNextAction) move).spendsResources();
    }

    static boolean worthPayment(MCTSNode payment, MCTSNode pass) {
        return pass.visits() > 0 && payment.visits() > 0 && payment.mean() > pass.mean()
                && (payment.mean() == 1 || payment.mean() - pass.mean() >= 0.01);
    }

    void reviewPriority(Game initial, List<MCTSNodeNextAction> moves, long start, long allowance) {
        review = new MaterialReview(this, initial, actor, start, allowance);
        try {
            // Check cost-free material and high X before the review clock expires.
            moves.sort(java.util.Comparator.comparingInt(m -> VariablePlays.order((PriorityNextAction) m)));
            SearchOrder.distinctFirst(moves, move -> ((PriorityNextAction) move).ability().getOriginalId());
            // Compare existing options before exploring new deployments. A
            // crowded position can consume the review budget on the first few.
            moves.sort(java.util.Comparator.comparingInt(move ->
                    move.isPass() || initial.getPermanent(((PriorityNextAction) move).ability().getSourceId()) == null ? 1 : 0));
            moves.removeIf(move -> review.hold((PriorityNextAction) move));
            review.removeDominated(moves);
        } finally {
            review = null;
        }
    }

    Game sample(Game live) {
        Game sim = live.createSimulationForAI();
        sim.setGameOptions(live.getOptions().copy());
        sim.getOptions().stopOnTurn = null;
        for (Player original : new ArrayList<>(sim.getPlayers().values())) {
            SimulatedPlayerMCTS player = new SimulatedPlayerMCTS(original, true);
            player.setSearch(this);
            sim.getState().getPlayers().put(player.getId(), player);
            // A determinization lasts the whole playout. Never re-deal a hand
            // at a descendant or consult another player's actual library order.
            StrategicPlan.sampleHidden(actor, player, sim);
        }
        return sim;
    }

    private void recordChoice(ComputerPlayer player) {
        String choice = player.takeChoiceNote();
        if (choice != null && line.size() < 5) {
            line.add(choice);
        }
    }

    private void preferIntent(MCTSPlayer player, List<MCTSNodeNextAction> moves) {
        UUID intended = player.intendedCard();
        if (intended != null) {
            // Break ties among unvisited actions, never displace the pass baseline.
            moves.sort(java.util.Comparator.comparingInt(m -> m.isPass() ? 0
                    : m.key.contains("/activate/" + intended + "/") ? 1 : 2));
        }
    }

    // Resolve both lines in the same hidden world without inventing future
    // plays. Only a completed comparison may override the search.
    private boolean avoidableLoss(Game world, MCTSNodeNextAction move, MCTSNodeNextAction pass) {
        forecasting = true;
        try {
            return forecast(world, move) == -1 && forecast(world, pass) == 1;
        } finally {
            forecasting = false;
        }
    }

    // A timeout, failed action or unverified stop is neutral. Only -1
    // (loss) versus +1 (survival or win) changes the selected action.
    private int forecast(Game world, MCTSNodeNextAction move) {
        if (expired()) {
            return 0;
        }
        countProbe();
        Game sim = world.createSimulationForAI();
        sim.setGameOptions(world.getOptions().copy());
        forecastSteps = 0;
        reachedWindow = false;
        if (!move.apply(sim.getPlayer(actor), sim)) {
            return 0;
        }
        sim.pause();
        sim.resume();
        if (expired() || sim.getTotalErrorsCount() != world.getTotalErrorsCount()) {
            return 0;
        }
        Player me = sim.getPlayer(actor);
        if (me.hasLost() || me.hasLeft()) {
            return -1;
        }
        return reachedWindow || me.hasWon() ? 1 : 0;
    }

    boolean decide(MCTSPlayer player, Game sim, NextAction decision) {
        if (forecasting) {
            if (expired() || ++forecastSteps > 128) {
                sim.pause();
            } else if (decision == NextAction.PRIORITY) {
                if (sim.getTurnNum() > firstTurn && actor.equals(sim.getActivePlayerId())
                        && sim.getTurnStepType() == mage.constants.PhaseStep.PRECOMBAT_MAIN) {
                    reachedWindow = true;
                    sim.pause();
                } else {
                    player.pass(sim);
                }
            } else if (decision == NextAction.SELECT_BLOCKERS && !CombatProbe.validBlocks(sim, player)) {
                sim.pause();
            }
            return false;
        }
        if (probe != null) {
            return probe.decide(player, sim, decision);
        }
        if (counterattack != null) {
            return counterattack.decide(player, sim, decision);
        }
        if (review != null) {
            return review.decide(player, sim, decision);
        }
        int turns = turnLimit;
        int offset = sim.getTurnNum() - firstTurn;
        if (offset >= turns) {
            sim.pause();
            return false;
        }
        if (expired() || ++decisions > MAX_DECISIONS * turns) {
            interrupted = true;
            sim.pause();
            return false;
        }
        furthest = Math.max(furthest, offset + 1);
        if (!verifying && decision == NextAction.PRIORITY && sim.getStack().size() <= resolutionDepth) {
            sim.pause();
            return false;
        }
        if ((quick || plan != null && actions >= plan.actions) && decision == NextAction.PRIORITY) {
            player.pass(sim);
            return false;
        }
        if (shortComparison && !verifying && decision == NextAction.SELECT_ATTACKERS
                && actor.equals(player.getId()) && rolloutAttack == null) {
            // Compare resolved alternatives at a common boundary. The root
            // already screened immediate finishes. Do not search the entire
            // declaration tree again inside every shallow priority sample.
            sim.pause();
            return false;
        }
        List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, sim);
        if (decision == NextAction.PRIORITY && moves.size() > 1) {
            review = new MaterialReview(this, sim, player.getId(), start, budget);
            try {
                moves.removeIf(option -> review.unsafeTarget((PriorityNextAction) option));
            } finally {
                review = null;
            }
        }
        preferIntent(player, moves);
        if (moves.isEmpty()) {
            sim.pause();
            return false;
        }
        MCTSNodeNextAction move;
        if (quick && decision == NextAction.SELECT_ATTACKERS && actor.equals(player.getId())
                && sim.getTurnNum() == firstTurn
                && sim.getOpponents(actor, true).size() == 1) {
            // A nested probe in the reference rollout must not monopolize
            // the remaining root comparisons. Dedicated verification keeps
            // its original deadline.
            long elapsed = System.nanoTime() - start;
            long limit = verifying ? budget : nestedLimit(budget, elapsed);
            probe = new CombatProbe(this, actor, sim, start, limit);
            try {
                MCTSNodeNextAction win = probe.findFinish(moves);
                if (win != null) {
                    winningAttack = win.key;
                    return win.apply(player, sim);
                }
                if (verifying) {
                    for (MCTSNodeNextAction option : moves) {
                        if (((SelectAttackersNextAction) option).size() == 0) {
                            return option.apply(player, sim);
                        }
                    }
                    interrupted = true;
                    sim.pause();
                    return false;
                }
            } finally {
                probe = null;
            }
        }
        if (decision == NextAction.SELECT_ATTACKERS && rolloutAttack != null
                && actor.equals(player.getId()) && sim.getTurnNum() == firstTurn) {
            String intent = rolloutAttack;
            rolloutAttack = null;
            // Use the projected line in the baseline rollout. Subsequent tree
            // searches still explore alternatives when the position changes.
            if (quick || rollout) {
                for (MCTSNodeNextAction option : moves) {
                    if (option.key.equals(intent)) {
                        return option.apply(player, sim);
                    }
                }
            }
        }
        if (decision == NextAction.SELECT_BLOCKERS && defensiveReply != null) {
            String reply = defensiveReply;
            defensiveReply = null;
            moves.sort(java.util.Comparator.comparing(m -> !m.key.equals(reply)));
            if (rollout && moves.get(0).key.equals(reply)) {
                return moves.get(0).apply(player, sim);
            }
        }
        if (moves.size() == 1) {
            move = moves.get(0);
        } else if (rollout) {
            // Randomly burning the remaining hand or life in a rollout makes even
            // passing look dangerous. Leave such commitments to tree selection.
            if (decision == NextAction.PRIORITY) {
                moves.removeIf(MCTSExecutor::costly);
            }
            move = moves.get(random.nextInt(moves.size()));
            if (player.intendedCard() != null) {
                for (MCTSNodeNextAction option : moves) {
                    if (option.key.contains("/activate/" + player.intendedCard() + "/")) {
                        move = option;
                        break;
                    }
                }
            }
        } else {
            move = cursor.select(moves, actor.equals(player.getId()));
            cursor = cursor.child(move.key);
            rollout = cursor.visits() == 0;
        }
        boolean trace = line != null && actor.equals(player.getId()) && decision == NextAction.PRIORITY;
        if (trace) {
            recordChoice(player);
        }
        if (!move.apply(player, sim)) {
            if (decision == NextAction.PRIORITY) {
                player.pass(sim);
            }
            return false;
        }
        if (trace && !move.isPass() && line.size() < 5) {
            line.add(move.describe(sim));
        }
        if (!move.isPass() && decision == NextAction.PRIORITY) {
            actions++;
        }
        return !move.isPass();
    }

    static final double SCORE_RANGE = 0.45;

    double evaluate(Game sim) {
        Player me = sim.getPlayer(actor);
        if (me.hasWon()) {
            return 1;
        }
        if (sim.checkIfGameIsOver()) {
            return sim.getPlayers().values().stream().anyMatch(Player::hasWon) ? 0 : 0.5;
        }
        if (me.hasLost() || me.hasLeft()) {
            return 0;
        }
        return heuristic(balance(sim, me), rootOffset);
    }

    // Keep one origin for every sample in this decision. Otherwise a large
    // initial imbalance flattens all nearby differences at the ends of tanh.
    static double offsetFor(double initial) {
        return initial - Math.max(-12, Math.min(12, initial));
    }

    static double heuristic(double balance, double offset) {
        return 0.5 + SCORE_RANGE * Math.tanh((balance - offset) / 12.0);
    }

    private double balance(Game sim, Player me) {
        double rival = sim.getOpponents(actor, true).stream().map(sim::getPlayer)
                .mapToDouble(p -> position(p, sim)).average().orElse(0);
        // Keep heuristic values strictly inside the terminal win/loss range.
        double potential = plan == null ? 0 : plan.potential(sim, me) / 80.0;
        return position(me, sim) + potential - rival;
    }

    static double lifeValue(int life) {
        return Math.min(life, 8) * 1.4 + Math.max(0, Math.min(life, 20) - 8) * 0.8
                + Math.max(0, life - 20) * 0.25;
    }

    // Estimate continuing benefits from live abilities, not printed card text.
    // Count a role once even when several abilities provide the same reward.
    static double recurring(Permanent source, Game game, int creatures) {
        boolean team = false, income = false, drain = false;
        for (mage.abilities.Ability ability : source.getAbilities(game)) {
            if (ability instanceof mage.abilities.keyword.LifelinkAbility) {
                drain = true;
            }
            if (!(ability instanceof mage.abilities.TriggeredAbility
                    || ability instanceof mage.abilities.ActivatedAbility)
                    || ability instanceof mage.abilities.SpellAbility
                    || ability instanceof mage.abilities.common.EntersBattlefieldTriggeredAbility
                    || ability.getCosts().stream().anyMatch(mage.abilities.costs.common.SacrificeSourceCost.class::isInstance)) {
                continue;
            }
            for (mage.abilities.effects.Effect effect : ability.getEffects()) {
                team |= effect instanceof mage.abilities.effects.common.continuous.BoostControlledEffect
                        && effect.getOutcome().isGood();
                income |= effect instanceof mage.abilities.effects.common.DrawCardSourceControllerEffect
                        || effect instanceof mage.abilities.effects.common.CreateTokenEffect;
            }
        }
        int allies = Math.max(0, creatures - (source.isCreature(game) ? 1 : 0));
        return (team ? 0.85 * Math.min(4, allies) : 0)
                + (income ? 0.85 : 0)
                + (drain ? 0.55 * Math.min(3, Math.max(0, source.getPower().getValue())) : 0);
    }

    // Evaluate the cost of paying with a blocker before a rollout can untap
    // it. Losing the last legal defender against an evasive threat matters most.
    static double lostCoverage(Game before, Game paid, UUID actor) {
        if (!actor.equals(before.getActivePlayerId())) {
            switch (before.getTurnStepType()) {
                case UPKEEP: case DRAW: case PRECOMBAT_MAIN: case BEGIN_COMBAT: case DECLARE_ATTACKERS:
                    break;
                default:
                    return 0;
            }
        }
        java.util.Collection<Permanent> defenders = before.getBattlefield().getAllActivePermanents(actor);
        boolean tapped = false;
        for (Permanent old : defenders) {
            if (!old.isTapped() && old.isCreature(before)) {
                Permanent now = paid.getPermanent(old.getId());
                if (now != null && now.isTapped()) {
                    tapped = true;
                    break;
                }
            }
        }
        if (!tapped) {
            return 0;
        }
        double cost = 0;
        for (UUID opponent : before.getOpponents(actor, true)) {
            for (Permanent threat : before.getBattlefield().getAllActivePermanents(opponent)) {
                if (!threat.isCreature(before) || paid.getPermanent(threat.getId()) == null) {
                    continue;
                }
                if (!actor.equals(before.getActivePlayerId())) {
                    boolean declared = before.getTurnStepType() == mage.constants.PhaseStep.DECLARE_ATTACKERS;
                    if (declared ? !before.getCombat().getAttackers().contains(threat.getId())
                            : !threat.canAttack(actor, before)) {
                        continue;
                    }
                }
                boolean covered = false, retained = false;
                for (Permanent blocker : defenders) {
                    if (blocker.isCreature(before) && blocker.canBlock(threat.getId(), before)) {
                        covered = true;
                        Permanent next = paid.getPermanent(blocker.getId());
                        if (next != null && next.canBlock(threat.getId(), paid)) {
                            retained = true;
                            break;
                        }
                    }
                }
                if (covered && !retained) {
                    cost = Math.max(cost, 0.018 * Math.min(4, Math.max(1, threat.getPower().getValue())));
                }
            }
        }
        return cost;
    }

    static double position(Player player, Game game) {
        // Credit delayed cards only up to the available hand space.
        long due = game.getState().getDelayed().stream()
                .filter(d -> player.getId().equals(d.getControllerId())
                        && d.getEffects().stream().anyMatch(ReturnToHandTargetEffect.class::isInstance))
                .count();
        int hand = player.getHand().size();
        long cards = hand + Math.min(due, Math.max(0, player.getMaxHandSize() - hand));
        // Refilling an empty hand is worth more than stockpiling extra cards.
        // Reduce that premium gradually as the player runs out of life.
        double premium = 0.8 * Math.min(1.0, Math.max(0, player.getLife() - 4) / 6.0);
        // Extra life matters most near lethal. A large cushion must not buy
        // the search permission to trade away an entire board for a few life.
        double score = lifeValue(player.getLife()) + 0.85 * cards + premium * Math.min(3, cards);
        java.util.Collection<Permanent> board = game.getBattlefield().getAllActivePermanents(player.getId());
        int creatures = (int) board.stream().filter(p -> p.isCreature(game)).count();
        for (Permanent permanent : board) {
            score += recurring(permanent, game, creatures);
            if (permanent.isCreature(game)) {
                // Retaining multiple options should outweigh a small, recoverable loss.
                score += 1.85 + 0.6 * Math.max(0, permanent.getPower().getValue())
                        + 0.4 * Math.max(0, permanent.getToughness().getValue())
                        + 0.18 * Math.min(8, permanent.getManaValue());
            } else {
                score += permanent.isLand(game) ? 1.5 : 1 + 0.5 * permanent.getManaValue();
            }
        }
        return score;
    }
}
