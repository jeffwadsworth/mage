package mage.server;

import mage.cards.Card;
import mage.cards.CardSetInfo;
import mage.cards.decks.Deck;
import mage.cards.s.Shock;
import mage.cards.basiclands.Forest;
import mage.constants.MultiplayerAttackOption;
import mage.constants.Rarity;
import mage.game.Game;
import mage.game.GameStates;
import mage.game.TwoPlayerDuel;
import mage.game.mulligan.MulliganType;
import mage.view.GameView;
import mage.constants.RangeOfInfluence;
import mage.game.GameInfo;
import mage.game.Table;
import mage.game.TwoPlayerMatch;
import mage.game.match.MatchOptions;
import mage.player.ai.ComputerPlayer7;
import mage.player.ai.ComputerPlayerMCTS;
import mage.player.human.HumanPlayer;
import mage.players.PlayerType;
import mage.view.MatchView;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LobbyReplayTest {
    private final MatchOptions options = new MatchOptions("Bots", "Two Player Duel", false);
    private final TwoPlayerMatch match = new TwoPlayerMatch(options);
    private final Table table = new Table(UUID.randomUUID(), "Two Player Duel", "Bots", "Owner", null,
            Arrays.asList(PlayerType.COMPUTER_MAD, PlayerType.COMPUTER_MONTE_CARLO),
            null, match, Collections.emptySet(), false);

    private final Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
            MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);

    @Test
    void replayInspectionUsesRecordedZonesAndNeverShowsFutureDecisions() {
        ComputerPlayer7 bot = new ComputerPlayer7("Bot", RangeOfInfluence.ALL, 3);
        ComputerPlayerMCTS other = new ComputerPlayerMCTS("Other", RangeOfInfluence.ALL, 3);
        game.addPlayer(bot, new Deck());
        game.addPlayer(other, new Deck());
        match.addPlayer(bot, new Deck());
        match.addPlayer(other, new Deck());
        UUID id = bot.getId();
        Card first = new Shock(id, new CardSetInfo("Shock", "M19", "156", Rarity.COMMON));
        Card second = new Forest(id, new CardSetInfo("Forest", "M19", "277", Rarity.LAND));
        game.loadCards(new java.util.HashSet<>(Arrays.asList(first, second)), id);
        bot.getLibrary().putOnTop(second, game);
        bot.getLibrary().putOnTop(first, game);
        game.setSaveGame(true);
        GameStates states = game.getGameStates();
        states.save(game.getState());
        assertThat(GameView.forReplay(game, 0, true).getAiSeats()).isEmpty();
        states.enableAnalysis();
        states.record(game, id, "MAD", "Priority", "before");
        bot.getLibrary().remove(first.getId(), game);
        bot.getHand().add(first);
        states.record(game, id, "MAD", "Priority", "after");

        GameView start = GameView.forReplay(game, 0, true);
        assertThat(start.getReplayDecisions()).hasSize(2);
        assertThat(start.getAiSeats()).hasSize(2).allMatch(seat -> seat.thinking == null);
        GameView later = GameView.forReplay(game, 2, false);
        assertThat(later.getReplayDecisions()).isNull();
        GameView.AiSeat drawn = later.getAiSeats().stream().filter(s -> id.equals(s.id)).findFirst().get();
        assertThat(drawn.hand).containsExactly("Shock");
        assertThat(drawn.library).containsExactly("Forest");
        assertThat(drawn.thinking.details).isEqualTo("after");
        GameView.AiSeat earlier = GameView.forReplay(game, 1, false).getAiSeats().stream()
                .filter(s -> id.equals(s.id)).findFirst().get();
        assertThat(earlier.hand).isEmpty();
        assertThat(earlier.library).containsExactly("Shock", "Forest");
        assertThat(earlier.thinking.details).isEqualTo("before");
        assertThat(new GameView(game.getState(), game, null, null).getAiSeats()).isEmpty();
    }

    @Test
    void replayWithHumanSeatDoesNotExposePrivateZones() {
        ComputerPlayer7 bot = new ComputerPlayer7("Bot", RangeOfInfluence.ALL, 3);
        HumanPlayer human = new HumanPlayer("Human", RangeOfInfluence.ALL, 3);
        match.addPlayer(human, new Deck());
        match.addPlayer(bot, new Deck());
        game.addPlayer(human, new Deck());
        game.addPlayer(bot, new Deck());
        game.setSaveGame(true);
        game.getGameStates().enableAnalysis();
        game.getGameStates().record(game, bot.getId(), "MAD", "Priority", "private");
        GameView view = GameView.forReplay(game, 0, true);
        assertThat(view.getAiSeats()).isEmpty();
        assertThat(view.getReplayDecisions()).isNull();
    }

    @Test
    void practiceShowsOnlyBotZonesAndLatestDecisionWithoutSavingHistory() {
        HumanPlayer human = new HumanPlayer("Solo", RangeOfInfluence.ALL, 3);
        ComputerPlayer7 bot = new ComputerPlayer7("Bot", RangeOfInfluence.ALL, 3);
        match.addPlayer(human, new Deck());
        match.addPlayer(bot, new Deck());
        game.addPlayer(human, new Deck());
        game.addPlayer(bot, new Deck());
        UUID id = bot.getId();
        Card first = new Shock(id, new CardSetInfo("Shock", "M19", "156", Rarity.COMMON));
        Card second = new Forest(id, new CardSetInfo("Forest", "M19", "277", Rarity.LAND));
        Card hand = first.copy();
        hand.assignNewId();
        game.loadCards(new java.util.HashSet<>(Arrays.asList(first, second, hand)), id);
        bot.getHand().add(hand);
        bot.getLibrary().putOnTop(second, game);
        bot.getLibrary().putOnTop(first, game);
        options.setRated(false);
        TableController.configureInspection(table, match, game);
        assertThat(GameStates.analyzing(game)).isTrue();
        game.getGameStates().record(game, id, "MAD", "Priority", "first");
        game.getGameStates().record(game, id, "MAD", "Priority", "second");
        assertThat(game.getGameStates().getSize()).isZero();
        assertThat(game.getGameStates().getDecisions()).isEmpty();
        assertThat(new GameView(game.getState(), game, null, UUID.randomUUID()).getAiSeats()).isEmpty();
        GameView view = new GameView(game.getState(), game, human.getId(), null);
        assertThat(view.getAiSeats()).hasSize(1);
        GameView.AiSeat seat = view.getAiSeats().get(0);
        assertThat(seat.hand).containsExactly("Shock");
        assertThat(seat.library).containsExactly("Shock", "Forest");
        assertThat(seat.thinking.details).isEqualTo("second");
    }

    @Test
    void ratedAndMultipleHumanGamesDoNotExposeBots() {
        match.addPlayer(new HumanPlayer("A", RangeOfInfluence.ALL, 3), new Deck());
        match.addPlayer(new ComputerPlayer7("B", RangeOfInfluence.ALL, 3), new Deck());
        options.setRated(true);
        TableController.configureInspection(table, match, game);
        assertThat(GameStates.analyzing(game)).isFalse();
        options.setRated(false);
        match.addPlayer(new HumanPlayer("C", RangeOfInfluence.ALL, 3), new Deck());
        TableController.configureInspection(table, match, game);
        assertThat(GameStates.analyzing(game)).isFalse();
    }

    @Test
    void onlyPublicBotTablesOptIn() {
        options.setSpectatorsAllowed(true);
        assertThat(TableController.recordBotMatch(table, match)).isFalse();
        match.addPlayer(new ComputerPlayer7("A", RangeOfInfluence.ALL, 3), new Deck());
        match.addPlayer(new ComputerPlayerMCTS("B", RangeOfInfluence.ALL, 3), new Deck());
        assertThat(TableController.recordBotMatch(table, match)).isTrue();
        TableController.configureInspection(table, match, game);
        assertThat(game.getGameStates().canInspect(null)).isTrue();
        options.setSpectatorsAllowed(false);
        assertThat(TableController.recordBotMatch(table, match)).isFalse();
        options.setSpectatorsAllowed(true);
        match.addPlayer(new HumanPlayer("C", RangeOfInfluence.ALL, 3), new Deck());
        assertThat(TableController.recordBotMatch(table, match)).isFalse();
    }

    @Test
    void finishedMatchRetainsOnlySuccessfulSavesInOrder() {
        for (int i = 0; i < 3; i++) {
            GameInfo info = new GameInfo(0, match.getId(), UUID.randomUUID(), "Finished", "", "", table.getId());
            match.getGamesInfo().add(info);
            if (i != 1) {
                info.markRecorded();
            }
        }
        match.setReplayAvailable(true);
        MatchView view = new MatchView(table);
        assertThat(view.isReplayAvailable()).isTrue();
        assertThat(view.getGames()).containsExactly(match.getGamesInfo().get(0).getGameId(),
                match.getGamesInfo().get(2).getGameId());
        assertThat(view.getGameNumber(1)).isEqualTo(3);
        match.getGamesInfo().get(1).markRecorded();
        assertThat(new MatchView(table).getGames()).hasSize(3);
    }
}
