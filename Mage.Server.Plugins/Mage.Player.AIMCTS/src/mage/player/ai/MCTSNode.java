package mage.player.ai;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * An open-loop tree. An edge describes a decision, not a particular hidden hand.
 * Keep only statistics here. The concrete action always comes from this playout.
 */
final class MCTSNode {
    private final Map<String, MCTSNode> children = new LinkedHashMap<>();
    private final MCTSNode parent;
    private int visits;
    private double reward;

    MCTSNode(MCTSNode parent) {
        this.parent = parent;
    }

    MCTSNode child(String key) {
        return children.computeIfAbsent(key, ignored -> new MCTSNode(this));
    }

    int visits() {
        return visits;
    }

    double mean() {
        return visits == 0 ? 0.5 : reward / visits;
    }

    void backpropagate(double value) {
        for (MCTSNode node = this; node != null; node = node.parent) {
            node.visits++;
            node.reward += value;
        }
    }

    // Rewards are always from the root player's perspective.
    double uct(boolean maximize) {
        if (visits == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double exploitation = maximize ? mean() : 1.0 - mean();
        return exploitation + Math.sqrt(2.0 * Math.log(Math.max(1, parent.visits)) / visits);
    }

    MCTSNodeNextAction select(List<MCTSNodeNextAction> legal, boolean maximize) {
        MCTSNodeNextAction best = null;
        double score = Double.NEGATIVE_INFINITY;
        for (MCTSNodeNextAction action : legal) {
            MCTSNode node = children.get(action.key);
            if (node == null || node.visits == 0) {
                return action;
            }
            double value = node.uct(maximize);
            if (value > score) {
                best = action;
                score = value;
            }
        }
        return best;
    }

    MCTSNodeNextAction best(List<MCTSNodeNextAction> legal) {
        MCTSNode leader = null;
        MCTSNodeNextAction result = null;
        for (MCTSNodeNextAction action : legal) {
            MCTSNode node = children.get(action.key);
            if (node == null || node.visits == 0) {
                continue;
            }
            if (leader == null || node.visits > leader.visits
                    || (node.visits == leader.visits && node.mean() > leader.mean())) {
                result = action;
                leader = node;
            }
        }
        return result;
    }
}
