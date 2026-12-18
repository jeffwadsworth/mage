
package mage.game;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import org.apache.log4j.Logger;

/**
 *
 * @author BetaSteward_at_googlemail.com
 */
public class GameStates implements Serializable {

    private static final long serialVersionUID = -892885620443015358L;

    /** Only explicitly opted-in, all-computer matches capture private search data. */
    private transient boolean capture;
    private List<Decision> decisions;

    public static final class Decision implements Serializable {
        private static final long serialVersionUID = 1L;
        public final int frame;
        public final int turn;
        public final String step;
        public final java.util.UUID player;
        public final String name;
        public final String engine;
        public final String action;
        public final String details;

        private Decision(Game game, int frame, java.util.UUID player, String engine, String action, String details) {
            this.frame = frame;
            this.turn = game.getTurnNum();
            this.step = String.valueOf(game.getTurnStepType());
            this.player = player;
            this.name = game.getPlayer(player).getName();
            this.engine = engine;
            this.action = action;
            this.details = details;
        }
    }

    public void enableAnalysis() {
        capture = true;
    }

    public static boolean analyzing(Game game) {
        return !game.isSimulation() && game.isSaveGame() && game.getGameStates() != null
                && game.getGameStates().capture;
    }

    public List<Decision> getDecisions() {
        return decisions == null ? java.util.Collections.emptyList() : java.util.Collections.unmodifiableList(decisions);
    }

    public void record(Game game, java.util.UUID player, String engine, String action, String details) {
        if (!analyzing(game) || game.getGameStates() != this) {
            return;
        }
        // Capture the board BEFORE the proposed action. Normal replay
        // snapshots alone miss passes and several decisions in combat.
        Decision decision = new Decision(game, states.size(), player, engine, action, details);
        save(game.getState());
        if (decisions == null) {
            decisions = new ArrayList<>();
        }
        decisions.add(decision);
    }

    private static final Logger logger = Logger.getLogger(GameStates.class);
    private final List<GameState> states;

    public GameStates() {
        this.states = new ArrayList<>();
    }

    public void save(GameState gameState) {
        states.add(gameState.copy());
        //logger.warn("states size: " + states.size());
    }

    public int getSize() {
        return states.size();
    }

    public GameState rollback(int index) {
        if (!states.isEmpty() && index < states.size()) {
            if (decisions != null) {
                decisions.removeIf(d -> d.frame > index);
            }
            while (states.size() > index + 1) {
                states.remove(states.size() - 1);
            }
            logger.trace("Rolling back state: " + index);
            return states.get(index);
        }
        return null;
    }

    public int remove(int index) {
        if (!states.isEmpty() && index < states.size()) {
            if (decisions != null) {
                decisions.removeIf(d -> d.frame >= index);
            }
            while (states.size() > index && !states.isEmpty()) {
                states.remove(states.size() - 1);
            }
        }
        return states.size();
    }

    public GameState get(int index) {
        if (index < states.size()) {
            return states.get(index);
        }
        return null;
    }

    public void clear() {
        states.clear();
        decisions = null;
    }
}
