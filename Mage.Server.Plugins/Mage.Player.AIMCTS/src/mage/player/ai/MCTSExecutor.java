package mage.player.ai;

import mage.abilities.effects.common.ReturnToHandTargetEffect;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.player.ai.MCTSPlayer.NextAction;
import mage.players.Player;
import mage.util.RandomUtil;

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
    private final long budget;
    private final MCTSNode root = new MCTSNode(null);
    private MCTSNode cursor;
    private long start;
    private int decisions;
    private int firstTurn;
    private boolean rollout;
    private CombatProbe probe;
    private DecisionLog log;
    private MaterialReview review;
    private String plannedAttack;
    private final Map<String, Double> immediate = new HashMap<>();
    private List<MCTSNodeNextAction> candidates = new ArrayList<>();
    private String defensiveReply;
    private final Map<String, String> replies = new HashMap<>();
    private final Map<String, String> continuations = new HashMap<>();

    void remember(PriorityNextAction move, String attack) {
        continuations.put(move.key, attack);
    }

    String tryAttack(Game game, long started, long allowance) {
        List<MCTSNodeNextAction> attacks = SelectAttackersNextAction.choices((MCTSPlayer) game.getPlayer(actor), game);
        attacks.sort(java.util.Comparator.comparingInt(m -> ((SelectAttackersNextAction) m).size()));
        if (attacks.size() <= 1) {
            return null;
        }
        probe = new CombatProbe(this, actor, game, started, allowance);
        try {
            probe.screen(attacks, new HashMap<>());
            return probe.bestAttack(attacks);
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

    private boolean expired() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - start >= budget;
    }

    MCTSNodeNextAction search(Game live, NextAction decision) {
        return search(live, decision, null);
    }

    MCTSNodeNextAction search(Game live, NextAction decision, String intent) {
        plannedAttack = intent;
        log = DecisionLog.enabled(live) ? new DecisionLog(actor, decision) : null;
        MCTSNodeNextAction selected = null;
        String status = "error";
        try {
            selected = run(live, decision);
            if (selected != null && continuations.containsKey(selected.key)) {
                ((PriorityNextAction) selected).plannedAttack = continuations.get(selected.key);
            }
            status = expired() ? "deadline" : root.visits() == 0 ? "forced/filtered" : "searched";
            return selected;
        } finally {
            if (log != null) {
                log.write(live, root, candidates, selected, status);
            }
        }
    }

    private MCTSNodeNextAction run(Game live, NextAction decision) {
        start = System.nanoTime();
        firstTurn = live.getTurnNum();
        Game initial = sample(live);
        MCTSPlayer player = (MCTSPlayer) initial.getPlayer(actor);
        List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, initial);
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
        if (moves.size() > 1 && decision == NextAction.PRIORITY) {
            review = new MaterialReview(this, initial, actor, start, budget / 3);
            try {
                moves.removeIf(move -> review.hold((PriorityNextAction) move));
            } finally {
                review = null;
            }
        }
        if (moves.size() <= 1) {
            return moves.isEmpty() ? null : moves.get(0);
        }
        CombatProbe combat = null;
        if (decision != NextAction.PRIORITY && live.getOpponents(actor, true).size() == 1) {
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
        // Measure pass before risking a scarce resource, even under a short deadline.
        if (decision == NextAction.PRIORITY) {
            moves.sort(java.util.Comparator.comparing(MCTSNodeNextAction::isPass).reversed());
        }
        preferIntent(player, moves);
        int startingLife = live.getPlayer(actor).getLife();
        for (int i = 0; i < iterations && !moves.isEmpty() && !expired(); i++) {
            Game sim = i == 0 ? initial : sample(live);
            MCTSNodeNextAction move = root.select(moves, true);
            defensiveReply = replies.get(move.key);
            cursor = root.child(move.key);
            rollout = cursor.visits() == 0;
            decisions = 0;
            actions = decision == NextAction.PRIORITY && !move.isPass() ? 1 : 0;
            furthest = 1;
            line = plan != null && live instanceof AiAnalysis ? new ArrayList<>() : null;
            Player current = sim.getPlayer(actor);
            if (!move.apply(current, sim)) {
                moves.remove(move);
                continue;
            }
            boolean paidLife = costly(move) && current.getLife() < startingLife;
            if (paidLife && current.getLife() <= 0) {
                moves.remove(move);
                continue;
            }
            boolean critical = paidLife && current.getLife() <= 3;
            if (decision == NextAction.SELECT_BLOCKERS
                    && !CombatProbe.validBlocks(sim, current)) {
                moves.remove(move);
                continue;
            }
            // The live callback is already inside the step. Resume after the
            // declaration instead of running the beginning of combat twice.
            sim.pause();
            sim.resume();
            if (sim.getTotalErrorsCount() != live.getTotalErrorsCount()) {
                continue;
            }
            double reward = evaluate(sim);
            if (combat != null) {
                reward = combat.adjust(move, reward);
            } else if (reward > 0 && reward < 1) {
                // Give a small preference to a verified gain now over relying
                // on a future opportunity to make the same play.
                reward = Math.min(0.99, reward + Math.min(0.02, 0.005 * immediate.getOrDefault(move.key, 0.0)));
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
            // Require a demonstrated win to spend the last few points of life.
            cursor.backpropagate(critical && reward < 1 ? 0 : reward);
        }
        MCTSNodeNextAction pass = moves.stream().filter(MCTSNodeNextAction::isPass).findFirst().orElse(null);
        if (pass != null) {
            MCTSNode baseline = root.child(pass.key);
            // Spending mana on an opponent's permanent also needs evidence against passing.
            moves.removeIf(move -> {
                if (!costly(move) && !((PriorityNextAction) move).usesRivalPermanent(actor, live)) {
                    return false;
                }
                MCTSNode node = root.child(move.key);
                if (!worthPayment(node, baseline) || plan != null && node.visits() < 2 && node.mean() < 1) {
                    note(live, move, "insufficient gain vs pass");
                    return true;
                }
                return false;
            });
        }
        MCTSNodeNextAction selected = root.best(moves);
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
        if (live instanceof AiAnalysis && selected != null) {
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

    private static boolean costly(MCTSNodeNextAction move) {
        return move instanceof PriorityNextAction && ((PriorityNextAction) move).spendsResources();
    }

    static boolean worthPayment(MCTSNode payment, MCTSNode pass) {
        return pass.visits() > 0 && payment.visits() > 0 && payment.mean() > pass.mean()
                && (payment.mean() == 1 || payment.mean() - pass.mean() >= 0.01);
    }

    private Game sample(Game live) {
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

    boolean decide(MCTSPlayer player, Game sim, NextAction decision) {
        if (probe != null) {
            return probe.decide(player, sim, decision);
        }
        if (review != null) {
            return review.decide(player, sim, decision);
        }
        int turns = plan == null ? 1 : plan.turns;
        int offset = sim.getTurnNum() - firstTurn;
        if (expired() || ++decisions > MAX_DECISIONS * turns || offset >= turns) {
            sim.pause();
            return false;
        }
        furthest = Math.max(furthest, offset + 1);
        if (plan != null && actions >= plan.actions && decision == NextAction.PRIORITY) {
            player.pass(sim);
            return false;
        }
        List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, sim);
        if (decision == NextAction.PRIORITY && moves.size() > 1 && sim.getStack().isEmpty()) {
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
            move = moves.get(RandomUtil.nextInt(moves.size()));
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
        double rival = sim.getOpponents(actor, true).stream().map(sim::getPlayer)
                .mapToDouble(p -> position(p, sim)).average().orElse(0);
        // Keep heuristic values strictly inside the terminal win/loss range.
        double potential = plan == null ? 0 : plan.potential(sim, me) / 80.0;
        return 0.5 + 0.45 * Math.tanh((position(me, sim) + potential - rival) / 12.0);
    }

    static double lifeValue(int life) {
        return Math.min(life, 8) * 1.4 + Math.max(0, Math.min(life, 20) - 8) * 0.8
                + Math.max(0, life - 20) * 0.25;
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
        for (Permanent permanent : game.getBattlefield().getAllActivePermanents(player.getId())) {
            if (permanent.isCreature(game)) {
                score += 1 + 0.6 * Math.max(0, permanent.getPower().getValue())
                        + 0.4 * Math.max(0, permanent.getToughness().getValue())
                        + 0.18 * Math.min(8, permanent.getManaValue());
            } else {
                score += permanent.isLand(game) ? 1.5 : 1 + 0.5 * permanent.getManaValue();
            }
        }
        return score;
    }
}
