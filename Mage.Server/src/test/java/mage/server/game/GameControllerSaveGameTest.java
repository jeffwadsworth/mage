package mage.server.game;

import mage.cards.Card;
import mage.cards.CardSetInfo;
import mage.cards.s.Shock;
import mage.constants.MultiplayerAttackOption;
import mage.constants.Rarity;
import mage.constants.Zone;
import mage.game.stack.Spell;
import mage.view.CardView;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.game.GameStates;
import mage.game.command.Dungeon;
import mage.game.command.DungeonRoom;
import mage.game.TwoPlayerDuel;
import mage.game.mulligan.MulliganType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.ObjectInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * @author JayDi85
 */
public class GameControllerSaveGameTest {

    private static Object roundTrip(Object value) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream output = new java.io.ObjectOutputStream(bytes)) {
            output.writeObject(value);
        }
        try (ObjectInputStream input = new ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            return input.readObject();
        }
    }

    @Test
    void saveTokenFactory() throws Exception {
        Card card = new mage.cards.s.SkyclaveApparition(UUID.randomUUID(),
                new CardSetInfo("Skyclave Apparition", "ZNR", "39", Rarity.RARE));
        assertThat(((Card) roundTrip(card)).getName()).isEqualTo(card.getName());
    }

    @Test
    void savePendingCounters() throws Exception {
        UUID player = UUID.randomUUID();
        mage.game.events.AddCountersEvent event = new mage.game.events.AddCountersEvent(
                UUID.randomUUID(), player, java.util.Collections.emptyList());
        event.addCounters(mage.counters.CounterType.P1P1.createInstance(3), player, null, true);
        mage.game.events.AddCountersEvent loaded = (mage.game.events.AddCountersEvent) roundTrip(event);
        assertThat(loaded.getCounters().get(0).getCount()).isEqualTo(3);
        assertThat(loaded.getCounters().get(0).getPlayerId()).isEqualTo(player);
    }

    @Test
    void replayPreservesLinkedRooms(@TempDir Path directory) {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        DungeonRoom start = new DungeonRoom("Entry");
        DungeonRoom exit = new DungeonRoom("Exit");
        start.addNextRoom(exit);
        Dungeon dungeon = new Dungeon("Route");
        UUID id = UUID.randomUUID();
        dungeon.setControllerId(id);
        dungeon.addRoom(start);
        dungeon.addRoom(exit);
        game.getState().getCommand().add(dungeon);
        dungeon.moveToNextRoom(id, game);
        game.setSaveGame(true);
        game.saveState(false);
        Path path = directory.resolve("rooms.game");
        assertThat(GameController.saveGame(game, path)).isTrue();
        Game loaded = GameReplay.loadGame(path);
        DungeonRoom room = loaded.getPlayerDungeon(id).getCurrentRoom();
        assertThat(room.getId()).isEqualTo(start.getId());
        assertThat(room.hasNextRoom()).isTrue();
    }

    @Test
    void replayUsesTargetOnRecordedSpellWhenSourceIsBackInDeck() {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        UUID owner = UUID.randomUUID();
        Card card = new Shock(owner, new CardSetInfo("Shock", "M19", "156", Rarity.COMMON));
        game.loadCards(java.util.Collections.singleton(card), owner);
        Spell recorded = new Spell(card, card.getSpellAbility().copy(), owner, Zone.HAND, game);
        UUID target = UUID.randomUUID();
        recorded.getSpellAbility().getTargets().get(0).addTarget(target, recorded.getSpellAbility(), game, true);
        assertThat(recorded.getSpellAbility().getCharacteristics(game)).isNotInstanceOf(Spell.class);
        assertThat(new CardView(recorded, game, false).getTargets()).containsExactly(target);
    }

    @Test
    void replayDisplaysSpellMissingFromFinishedGame() {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        UUID owner = UUID.randomUUID();
        Card card = new Shock(owner, new CardSetInfo("Shock", "M19", "156", Rarity.COMMON));
        Spell recorded = new Spell(card, card.getSpellAbility(), owner, Zone.HAND, game);
        assertThat(recorded.getSpellAbility().getCharacteristics(game)).isNull();
        assertThat(new CardView(recorded, game, false).getName()).isEqualTo(card.getName());
    }

    @Test
    void replayStepsFromDisplayedFrameAndClampsAtStart() {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        game.setSaveGame(true);
        game.saveState(false);
        game.saveState(false);
        GameReplay replay = new GameReplay(game);
        replay.start();
        GameStates frames = game.getGameStates();
        assertThat(replay.next()).isSameAs(frames.get(0));
        assertThat(replay.previous()).isSameAs(frames.get(0));
        assertThat(replay.next()).isSameAs(frames.get(1));
        assertThat(replay.previous()).isSameAs(frames.get(0));
        assertThat(replay.next()).isSameAs(frames.get(1));
        assertThat(replay.next()).isNull();
        replay.start();
        assertThat(replay.next()).isSameAs(frames.get(0));
    }

    @Test
    void tournamentArchiveSurvivesSessionCleanup(@TempDir Path tempDir) throws IOException {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        game.setSaveGame(true);
        game.saveState(false);
        Path archive = tempDir.resolve("tournaments");
        assertThat(GameReplay.tournamentReplays(archive)).isEmpty();
        assertThat(GameReplay.archive(game, archive, "Bot Cup")).isTrue();
        Files.createFile(archive.resolve("partial.game"));
        Files.createFile(archive.resolve("incomplete.tmp"));
        assertThat(GameReplay.tournamentReplays(archive)).containsOnlyKeys(game.getId());
        assertThat(GameReplay.tournamentReplays(archive).get(game.getId())).startsWith("Bot Cup");
        Game restored = GameReplay.loadGame(archive.resolve(game.getId() + ".game"));
        assertThat(restored.getId()).isEqualTo(game.getId());
        assertThat(restored.getGameStates().getSize()).isEqualTo(1);
    }

    @Test
    void decisionsSurviveSaveLoadAndSeek(@TempDir Path dir) {
        Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        mage.players.Player player = new mage.player.ai.ComputerPlayer7("A", RangeOfInfluence.ALL, 3);
        game.addPlayer(player, new mage.cards.decks.Deck());
        game.setSaveGame(true);
        GameStates states = game.getGameStates();
        states.record(game, player.getId(), "MAD", "Priority", "unrequested");
        assertThat(states.getDecisions()).isEmpty();
        states.enableAnalysis();
        game.saveState(false);
        states.record(game, player.getId(), "MAD", "Priority", "Selected play");
        game.saveState(false);
        Path file = dir.resolve("recorded.game");
        assertThat(GameController.saveGame(game, file)).isTrue();
        Game restored = GameReplay.loadGame(file);
        GameReplay cursor = new GameReplay(restored);
        cursor.start();
        assertThat(restored.getGameStates().getDecisions()).hasSize(1);
        GameStates.Decision choice = restored.getGameStates().getDecisions().get(0);
        assertThat(choice.player).isEqualTo(player.getId());
        assertThat(choice.details).isEqualTo("Selected play");
        assertThat(choice.frame).isEqualTo(1);
        cursor.next();
        cursor.skip(Integer.MAX_VALUE);
        assertThat(cursor.frame()).isEqualTo(2);
        cursor.skip(-1);
        assertThat(cursor.frame()).isEqualTo(choice.frame);
        cursor.skip(Integer.MIN_VALUE);
        assertThat(cursor.frame()).isZero();
        assertThat(GameStates.analyzing(restored)).isFalse();
    }

    @Test
    void test_SaveGame_WritesCompleteArchive(@TempDir Path tempDir) throws IOException, ClassNotFoundException {
        Game game = new TwoPlayerDuel(
                MultiplayerAttackOption.LEFT,
                RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0),
                60, 20, 7
        );
        game.setSaveGame(true);
        game.saveState(false);

        Path file = tempDir.resolve(game.getId() + ".game");
        assertThat(GameController.saveGame(game, file)).isTrue();

        try (InputStream stream = Files.newInputStream(file);
             InputStream gzip = new GZIPInputStream(stream);
             ObjectInputStream input = new ObjectInputStream(gzip)) {
            Game loadedGame = (Game) input.readObject();
            GameStates loadedStates = (GameStates) input.readObject();
            assertThat(loadedGame.getId()).isEqualTo(game.getId());
            assertThat(loadedStates.getSize()).isEqualTo(1);
            assertThat(input.read()).isEqualTo(-1); // verify complete GZIP trailer
        }
    }

    @Test
    void test_SaveGame_MissingParentDirectoryReturnsFalse(@TempDir Path tempDir) {
        Game game = new TwoPlayerDuel(
                MultiplayerAttackOption.LEFT,
                RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0),
                60, 20, 7
        );

        Path file = tempDir.resolve("missing").resolve(game.getId() + ".game");
        assertThat(GameController.saveGame(game, file)).isFalse();
        assertThat(Files.exists(file)).isFalse();
    }
}
