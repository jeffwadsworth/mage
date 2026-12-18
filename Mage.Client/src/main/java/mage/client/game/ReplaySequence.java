package mage.client.game;

import mage.client.SessionHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import javax.swing.Timer;

/** A match uses the existing server replay session for each game in turn. */
public final class ReplaySequence {
    private static final ConcurrentMap<UUID, ReplaySequence> opening = new ConcurrentHashMap<>();
    private final List<UUID> games;
    private final java.util.function.Consumer<UUID> request;
    private int index;
    UUID followedPlayer;
    boolean autoplay;

    ReplaySequence(List<UUID> games, java.util.function.Consumer<UUID> request) {
        this.games = new ArrayList<>(games);
        this.request = request;
    }

    public static void play(List<UUID> games) {
        if (!games.isEmpty()) {
            new ReplaySequence(games, SessionHandler::replayGame).open(true);
        }
    }

    void open(boolean play) {
        UUID id = games.get(index);
        autoplay = play;
        opening.put(id, this);
        // Missing server files produce an error message instead of an init callback.
        Timer expiry = new Timer(60000, event -> opening.remove(id, this));
        expiry.setRepeats(false);
        expiry.start();
        request.accept(id);
    }

    static ReplaySequence take(UUID id) {
        return opening.remove(id);
    }

    boolean hasNext() {
        return index + 1 < games.size();
    }

    String label() {
        return "Game " + (index + 1) + " of " + games.size();
    }

    void advance(boolean play) {
        if (hasNext()) {
            index++;
            open(play);
        }
    }
}
