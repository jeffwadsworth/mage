package mage.player.ai;

import mage.game.Game;
import mage.players.Player;

import java.util.UUID;

/** A replayable move. No references to the game or its players. */
abstract class MCTSNodeNextAction {
    final String key;

    MCTSNodeNextAction(UUID actor, String decision) {
        key = actor + "/" + decision;
    }

    String describe(Game game) {
        return key;
    }

    abstract boolean apply(Player player, Game game);

    boolean isPass() {
        return false;
    }
}
