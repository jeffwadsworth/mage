import mage.abilities.Ability;
import mage.cards.Card;
import mage.cards.CardSetInfo;
import mage.cards.decks.Deck;
import mage.constants.*;
import mage.game.Game;
import mage.game.GameOptions;
import mage.game.TwoPlayerDuel;
import mage.game.match.Match;
import mage.game.match.MatchPlayer;
import mage.game.mulligan.MulliganType;
import mage.player.ai.ComputerPlayer7;
import mage.player.ai.ComputerPlayerMCTS;
import mage.player.ai.OldComputerPlayer7;
import mage.players.Player;
import mage.util.RandomUtil;
import org.apache.log4j.Level;
import org.apache.log4j.LogManager;

import java.lang.reflect.Proxy;
import java.util.*;
import java.util.stream.Collectors;

/** Standalone mirror matches. Run with mirrors.py outside the unit test suite. */
public class Arena extends TwoPlayerDuel {
    private static final String[] LISTS = {
            "Mountain,Raging Goblin,Jackal Pup,Goblin Piker,Nest Robber,Goblin Chariot,Lava Spike,Volcanic Hammer,Incendiary Flow,Lightning Bolt",
            "Island,Counterspell,Cancel,Unsummon,Divination,Mind Control,Wind Drake,Phantom Monster,Air Elemental,Snapping Drake",
            "Forest,Llanowar Elves,Runeclaw Bear,Leatherback Baloth,Centaur Courser,Rabid Bite,Giant Growth,Deadbridge Goliath,Craw Wurm,Axebane Stag",
            "Plains,Savannah Lions,Elite Vanguard,Silvercoat Lion,Youthful Knight,White Knight,Serra Angel,Blade of the Sixth Pride,Porcelain Legionnaire,Leonin Skyhunter"
    };

    Arena() {
        super(MultiplayerAttackOption.MULTIPLE, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        GameOptions options = new GameOptions();
        options.skipInitShuffling = true;
        setGameOptions(options);
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }

    private static void log(String message) {
        System.out.println("@" + now() + " " + message);
    }

    @Override
    public void informPlayers(String message) {
        log("LOG " + message.replaceAll("<[^>]*>", ""));
        super.informPlayers(message);
    }

    private static void stamp(Game game, Player player, String action, long start) {
        log("D " + game.getTurnNum() + " " + player.getName() + " " + action + " "
                + (now() - start) + " " + game.getTurnStepType());
    }

    // Inherited copy() methods deliberately return the uninstrumented players.
    // Simulated moves must never contribute additional timing samples.
    static class Current extends ComputerPlayer7 {
        Current() {
            super("New", RangeOfInfluence.ALL, 3);
        }

        @Override
        public void beginTurn(Game game) {
            if (game.getActivePlayerId() != null) {
                log("TURN " + game.getTurnNum() + " " + getName() + " " + getLife());
            }
            super.beginTurn(game);
        }

        @Override
        public boolean priority(Game game) {
            long start = now();
            try {
                return super.priority(game);
            } finally {
                stamp(game, this, "P", start);
            }
        }

        @Override
        public void selectAttackers(Game game, UUID actor) {
            long start = now();
            super.selectAttackers(game, actor);
            stamp(game, this, "A", start);
        }

        @Override
        public void selectBlockers(Ability source, Game game, UUID actor) {
            long start = now();
            super.selectBlockers(source, game, actor);
            stamp(game, this, "B", start);
        }
    }

    static class Original extends OldComputerPlayer7 {
        Original() {
            super("Old", RangeOfInfluence.ALL, 3);
        }

        @Override
        public void beginTurn(Game game) {
            if (game.getActivePlayerId() != null) {
                log("TURN " + game.getTurnNum() + " " + getName() + " " + getLife());
            }
            super.beginTurn(game);
        }

        @Override
        public boolean priority(Game game) {
            long start = now();
            try {
                return super.priority(game);
            } finally {
                stamp(game, this, "P", start);
            }
        }

        @Override
        public void selectAttackers(Game game, UUID actor) {
            long start = now();
            super.selectAttackers(game, actor);
            stamp(game, this, "A", start);
        }

        @Override
        public void selectBlockers(Ability source, Game game, UUID actor) {
            long start = now();
            super.selectBlockers(source, game, actor);
            stamp(game, this, "B", start);
        }
    }

    static class MonteCarlo extends ComputerPlayerMCTS {
        MonteCarlo() {
            super("MC", RangeOfInfluence.ALL, 3);
        }

        @Override
        public void beginTurn(Game game) {
            if (game.getActivePlayerId() != null) {
                log("TURN " + game.getTurnNum() + " " + getName() + " " + getLife());
            }
            super.beginTurn(game);
        }

        @Override
        public boolean priority(Game game) {
            long start = now();
            try {
                return super.priority(game);
            } finally {
                stamp(game, this, "P", start);
            }
        }

        @Override
        public void selectAttackers(Game game, UUID actor) {
            long start = now();
            super.selectAttackers(game, actor);
            stamp(game, this, "A", start);
        }

        @Override
        public void selectBlockers(Ability source, Game game, UUID actor) {
            long start = now();
            super.selectBlockers(source, game, actor);
            stamp(game, this, "B", start);
        }
    }

    private void seat(Player player, int seed, int list) throws Exception {
        Deck deck = new Deck();
        List<Card> cards = new ArrayList<>();
        String[] names = LISTS[list].split(",");
        for (String name : names) {
            boolean land = name.equals(names[0]);
            String group = land ? "basiclands" : name.substring(0, 1).toLowerCase(Locale.ROOT);
            String cardClass = "mage.cards." + group + "." + name.replace(" of the ", " Of The ").replace(" ", "");
            for (int k = 0; k < (land ? 24 : 4); k++) {
                cards.add((Card) Class.forName(cardClass).getConstructor(UUID.class, CardSetInfo.class)
                        .newInstance(player.getId(), new CardSetInfo(name, "M10", "1", Rarity.COMMON)));
            }
        }
        Collections.shuffle(cards, new Random(seed));
        deck.getCards().addAll(cards);
        // MatchPlayer reads the number of wins needed for this single-game match.
        Match match = (Match) Proxy.newProxyInstance(Match.class.getClassLoader(), new Class[]{Match.class},
                (proxy, method, args) -> {
                    if ("getWinsNeeded".equals(method.getName())) {
                        return 1;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        player.setMatchPlayer(new MatchPlayer(player, deck, match));
        player.init(this);
        loadCards(deck.getCards(), player.getId());
        addPlayer(player, deck);
        player.getLibrary().clear();
        for (Card card : cards) {
            player.getLibrary().putOnBottom(card, this);
        }
        log("DECK " + player.getName() + " " + player.getLibrary().getCards(this).stream()
                .map(Card::getName).collect(Collectors.joining(",")));
    }

    public static void main(String[] args) {
        LogManager.getLoggerRepository().setThreshold(Level.WARN);
        try {
            for (String code : args) {
                log("GAME " + code);
                Arena game = new Arena();
                int n = Integer.parseInt(code.substring(1));
                Player current = new Current();
                Player rival = code.startsWith("O") ? new Original() : new MonteCarlo();
                Player first = n % 2 == 0 ? current : rival;
                int seed = 7900 + (n / 2) * 2;
                RandomUtil.setSeed(seed);
                game.seat(first, seed, n / 10);
                game.seat(first == current ? rival : current, seed + 1, n / 10);
                game.setStartingPlayerId(first.getId());
                game.getOptions().stopOnTurn = 51;
                game.getOptions().stopAtStep = PhaseStep.UNTAP;
                game.start(first.getId());
                log("END " + code + " " + game.getWinner() + " " + game.getTurnNum()
                        + " errors=" + game.getTotalErrorsCount());
            }
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
        System.exit(0); // The simulator pools live for the lifetime of the JVM.
    }
}
