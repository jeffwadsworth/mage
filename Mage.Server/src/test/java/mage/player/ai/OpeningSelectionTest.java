package mage.player.ai;

import mage.cards.Card;
import mage.cards.CardSetInfo;
import mage.cards.basiclands.Forest;
import mage.cards.decks.Deck;
import mage.cards.g.GenesisWave;
import mage.constants.MultiplayerAttackOption;
import mage.constants.Outcome;
import mage.constants.RangeOfInfluence;
import mage.constants.Rarity;
import mage.filter.FilterCard;
import mage.game.Game;
import mage.game.TwoPlayerDuel;
import mage.game.mulligan.MulliganType;
import mage.target.common.TargetCardInHand;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OpeningSelectionTest {
    private final Game game = new TwoPlayerDuel(MultiplayerAttackOption.LEFT, RangeOfInfluence.ALL,
            MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
    private final ComputerPlayerMCTS bot = new ComputerPlayerMCTS("Bot", RangeOfInfluence.ALL, 1);
    private final UUID id = bot.getId();

    @Test
    void openingReductionPreservesViableHand() {
        game.addPlayer(bot, new Deck());
        HashSet<Card> cards = new HashSet<>();
        for (int i = 0; i < 7; i++) {
            Card card = i < 2 ? new Forest(id, new CardSetInfo("Forest", "M19", "277", Rarity.LAND))
                    : new GenesisWave(id, new CardSetInfo("Genesis Wave", "SOM", "122", Rarity.RARE));
            cards.add(card);
            bot.getHand().add(card);
        }
        game.loadCards(cards, id);
        TargetCardInHand choice = new TargetCardInHand(new FilterCard());
        assertThat(bot.chooseTarget(Outcome.Discard, choice, null, game)).isTrue();
        assertThat(game.getCard(choice.getFirstTarget())).isInstanceOf(GenesisWave.class);
    }

    @Test
    void madAnalysisUsesSimulatedAmountAndLeavesTemplateUnchanged() {
        Card spell = new GenesisWave(id, new CardSetInfo("Genesis Wave", "SOM", "122", Rarity.RARE));
        game.loadCards(java.util.Collections.singleton(spell), id);
        assertThat(AiAnalysis.describe(game, spell.getSpellAbility(), 2)).contains("X=2").doesNotContain("X=0");
        assertThat(AiAnalysis.describe(game, spell.getSpellAbility(), 5)).contains("X=5");
        assertThat(AiAnalysis.describe(game, spell.getSpellAbility())).contains("X=0");
    }
}
