package mage.player.ai;

import mage.abilities.effects.common.ReturnToHandTargetEffect;
import mage.cards.Card;
import mage.constants.Zone;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.player.ai.MCTSPlayer.NextAction;
import mage.players.Player;
import mage.util.RandomUtil;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
    private final long budget;
    private final MCTSNode root = new MCTSNode(null);
    private MCTSNode cursor;
    private long start;
    private int decisions;
    private int firstTurn;
    private boolean rollout;

    MCTSExecutor(UUID actor, int skill) {
        this.actor = actor;
        iterations = 8 + 6 * skill;
        budget = TimeUnit.MILLISECONDS.toNanos(300L + 200L * skill);
    }

    private boolean expired() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - start >= budget;
    }

    MCTSNodeNextAction search(Game live, NextAction decision) {
        start = System.nanoTime();
        firstTurn = live.getTurnNum();
        Game initial = sample(live);
        MCTSPlayer player = (MCTSPlayer) initial.getPlayer(actor);
        List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, initial);
        if (decision == NextAction.PRIORITY) {
            moves.removeIf(move -> ((PriorityNextAction) move).shouldHold(initial));
        }
        if (moves.size() <= 1) {
            return moves.isEmpty() ? null : moves.get(0);
        }
        // Measure pass before risking a scarce resource, even under a short deadline.
        if (moves.stream().anyMatch(MCTSExecutor::costly)) {
            moves.sort(java.util.Comparator.comparing(MCTSNodeNextAction::isPass).reversed());
        }
        int startingLife = live.getPlayer(actor).getLife();
        for (int i = 0; i < iterations && !moves.isEmpty() && !expired(); i++) {
            Game sim = i == 0 ? initial : sample(live);
            MCTSNodeNextAction move = root.select(moves, true);
            cursor = root.child(move.key);
            rollout = cursor.visits() == 0;
            decisions = 0;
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
                    && (!sim.getCombat().checkBlockRestrictions(current, sim)
                    || !sim.getCombat().checkBlockRequirementsAfter(current, current, sim)
                    || !sim.getCombat().checkBlockRestrictionsAfter(current, current, sim))) {
                moves.remove(move);
                continue;
            }
            // The live callback is already inside the step. Resume after the
            // declaration instead of running the beginning of combat twice.
            sim.pause();
            sim.resume();
            double reward = evaluate(sim);
            // Require a demonstrated win to spend the last few points of life.
            cursor.backpropagate(critical && reward < 1 ? 0 : reward);
        }
        MCTSNodeNextAction pass = moves.stream().filter(MCTSNodeNextAction::isPass).findFirst().orElse(null);
        if (pass != null) {
            MCTSNode baseline = root.child(pass.key);
            moves.removeIf(move -> costly(move) && !worthPayment(root.child(move.key), baseline));
        }
        MCTSNodeNextAction selected = root.best(moves);
        if (live instanceof AiAnalysis && selected != null) {
            MCTSNodeNextAction choice = selected;
            List<String> rows = new ArrayList<>();
            while (selected != null && rows.size() < 5) {
                MCTSNode node = root.child(selected.key);
                rows.add(String.format(java.util.Locale.ROOT, "%.3f mean / %d visits   %s",
                        node.mean(), node.visits(), selected.describe(live)));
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
            randomizeHiddenCards(player, sim);
        }
        return sim;
    }

    private void randomizeHiddenCards(Player player, Game sim) {
        Card top = player.isTopCardRevealed() && player.getLibrary().hasCards()
                ? player.getLibrary().removeFromTop(sim) : null;
        Set<Card> hidden = new LinkedHashSet<>();
        if (!actor.equals(player.getId())) {
            for (Card card : player.getHand().getCards(sim)) {
                if (sim.getState().getRevealed().getCard(card.getId(), sim) == null) {
                    hidden.add(card);
                }
            }
        }
        for (Card card : hidden) {
            player.getHand().remove(card.getId());
        }
        player.getLibrary().addAll(hidden, sim);
        player.getLibrary().shuffle();
        for (int i = 0; i < hidden.size(); i++) {
            Card card = player.getLibrary().drawFromTop(sim);
            card.setZone(Zone.HAND, sim);
            player.getHand().add(card);
        }
        if (top != null) {
            player.getLibrary().putOnTop(top, sim);
        }
    }

    boolean decide(MCTSPlayer player, Game sim, NextAction decision) {
        if (expired() || ++decisions > MAX_DECISIONS || sim.getTurnNum() > firstTurn) {
            sim.pause();
            return false;
        }
        List<MCTSNodeNextAction> moves = MCTSNextActionFactory.choices(decision, player, sim);
        if (moves.isEmpty()) {
            sim.pause();
            return false;
        }
        MCTSNodeNextAction move;
        if (moves.size() == 1) {
            move = moves.get(0);
        } else if (rollout) {
            // Randomly burning the remaining hand or life in a rollout makes even
            // passing look dangerous. Leave such commitments to tree selection.
            if (decision == NextAction.PRIORITY) {
                moves.removeIf(MCTSExecutor::costly);
            }
            move = moves.get(RandomUtil.nextInt(moves.size()));
        } else {
            move = cursor.select(moves, actor.equals(player.getId()));
            cursor = cursor.child(move.key);
            rollout = cursor.visits() == 0;
        }
        if (!move.apply(player, sim)) {
            if (decision == NextAction.PRIORITY) {
                player.pass(sim);
            }
            return false;
        }
        return !move.isPass();
    }

    private double evaluate(Game sim) {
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
        double rival = sim.getOpponents(actor).stream().map(sim::getPlayer)
                .mapToDouble(p -> position(p, sim)).average().orElse(0);
        // Keep heuristic values strictly inside the terminal win/loss range.
        return 0.5 + 0.45 * Math.tanh((position(me, sim) - rival) / 12.0);
    }

    private static double position(Player player, Game game) {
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
        double score = player.getLife() + 0.75 * cards + premium * Math.min(3, cards);
        for (Permanent permanent : game.getBattlefield().getAllActivePermanents(player.getId())) {
            if (permanent.isCreature(game)) {
                score += 1 + 0.6 * permanent.getPower().getValue() + 0.4 * permanent.getToughness().getValue();
            } else {
                score += permanent.isLand(game) ? 1.5 : 1 + 0.5 * permanent.getManaValue();
            }
        }
        return score;
    }
}
