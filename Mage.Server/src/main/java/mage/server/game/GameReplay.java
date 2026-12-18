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
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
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

    int frame() {
        return stateIndex;
    }

    // The existing skip request also supports signed offsets for navigating
    // the analysis index. Clamp before narrowing to avoid integer overflow.
    GameState skip(int offset) {
        if (offset > 0 && stateIndex == savedGame.getSize() - 1) {
            return null;
        }
        stateIndex = (int) Math.max(0L, Math.min(savedGame.getSize() - 1L, (long) stateIndex + offset));
        return savedGame.get(stateIndex);
    }

    public GameState previous() {
        stateIndex = Math.max(0, stateIndex - 1);
        return savedGame.get(stateIndex);
    }

    public Game getGame() {
        return this.game;
    }

    // The server clears loose .game files at startup. Keep public bot
    // tournaments separately and list them without deserializing any games.
    static final Path ARCHIVE = Paths.get("saved", "tournaments");

    static boolean archive(Game game, Path directory, String label) throws IOException {
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "recording-", ".tmp");
        try {
            if (!GameController.saveGame(game, temp)) {
                return false;
            }
            Files.write(directory.resolve(game.getId() + ".txt"), label.getBytes(StandardCharsets.UTF_8));
            // Publish only after the gzip stream and metadata are complete.
            Files.move(temp, directory.resolve(game.getId() + ".game"));
            return true;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static Map<UUID, String> tournamentReplays() {
        return tournamentReplays(ARCHIVE);
    }

    static Map<UUID, String> tournamentReplays(Path directory) {
        Map<String, UUID> newest = new TreeMap<>(java.util.Comparator.reverseOrder());
        Map<UUID, String> result = new LinkedHashMap<>();
        if (!Files.isDirectory(directory)) {
            return result;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "*.game")) {
            for (Path path : files) {
                try {
                    String name = path.getFileName().toString();
                    UUID id = UUID.fromString(name.substring(0, name.length() - 5));
                    Path metadata = directory.resolve(id + ".txt");
                    if (Files.isRegularFile(path) && Files.size(path) > 0 && Files.size(metadata) <= 8192) {
                        String label = new String(Files.readAllBytes(metadata), StandardCharsets.UTF_8);
                        newest.put(label + "  [" + id + "]", id);
                    }
                } catch (IOException | IllegalArgumentException ignored) {
                    // Ignore incomplete recordings and unrelated files.
                }
            }
        } catch (IOException ex) {
            logger.error("Cannot list tournament recordings", ex);
        }
        newest.forEach((label, id) -> result.put(id, label.substring(0, label.lastIndexOf("  ["))));
        return result;
    }

    private static Game loadGame(UUID gameId) {
        Path archived = ARCHIVE.resolve(gameId + ".game");
        return loadGame(Files.isRegularFile(archived) ? archived : Paths.get("saved", gameId + ".game"));
    }

    static Game loadGame(Path recording) {
        try (InputStream file = Files.newInputStream(recording);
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
            logger.error("Cannot load game " + recording, e);
        }
        return null;
    }
}
