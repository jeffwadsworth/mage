package mage.server;

import mage.cards.decks.Deck;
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

    @Test
    void onlyPublicBotTablesOptIn() {
        options.setSpectatorsAllowed(true);
        assertThat(TableController.recordBotMatch(table, match)).isFalse();
        match.addPlayer(new ComputerPlayer7("A", RangeOfInfluence.ALL, 3), new Deck());
        match.addPlayer(new ComputerPlayerMCTS("B", RangeOfInfluence.ALL, 3), new Deck());
        assertThat(TableController.recordBotMatch(table, match)).isTrue();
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
