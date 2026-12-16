package mage.server.game;

import mage.game.Game;
import mage.game.GameState;
import mage.game.GameStates;
import mage.server.util.PluginUtil;
import mage.util.CopierObjectInputStream;
import org.apache.log4j.Logger;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInput;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

/**
 * Cursor over a recorded game. The index denotes the displayed frame.
 *
 * @author BetaSteward_at_googlemail.com
 */
public class GameReplay {

    private static final Logger logger = Logger.getLogger(GameReplay.class);

    private final GameStates savedGame;
    private final Game game;
    private int stateIndex;

    public GameReplay(UUID gameId) {
        this(loadGame(gameId));
    }

    GameReplay(Game game) {
        if (game == null || game.getGameStates() == null || game.getGameStates().getSize() == 0) {
            throw new IllegalStateException("No recorded frames");
        }
        this.game = game;
        this.savedGame = game.getGameStates();
    }

    public void start() {
        this.stateIndex = -1;
    }

    public GameState next() {
        if (stateIndex + 1 < savedGame.getSize()) {
            return savedGame.get(++stateIndex);
        }
        return null;
    }

    public GameState previous() {
        stateIndex = Math.max(0, stateIndex - 1);
        return savedGame.get(stateIndex);
    }

    public Game getGame() {
        return this.game;
    }

    private static Game loadGame(UUID gameId) {
        try (InputStream file = Files.newInputStream(Paths.get("saved/" + gameId.toString() + ".game"));
             InputStream buffer = new BufferedInputStream(file);
             InputStream gzip = new GZIPInputStream(buffer);
             ObjectInput input = new CopierObjectInputStream(PluginUtil.classLoader, gzip)) {
            Game loadGame = (Game) input.readObject();
            GameStates states = (GameStates) input.readObject();
            loadGame.loadGameStates(states);
            return loadGame;
        } catch (ClassNotFoundException e) {
            logger.fatal("Cannot load game. Class not found.", e);
        } catch (IOException e) {
            logger.fatal("Cannot load game:" + gameId, e);
        }
        return null;
    }
}
