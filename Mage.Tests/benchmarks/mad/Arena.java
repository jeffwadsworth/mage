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

    private static final boolean STRESS = Boolean.getBoolean("mad.stress");
    private static final String[] STRESS_LISTS = {
            // 12 basic lands and four copies of each subsequent entry.
            "Swamp,Swamp,Swamp,Swamp,Dread Shade,Necropotence,Drudge Skeletons,Vampire Nighthawk,Sign in Blood,Disfigure,Gray Merchant of Asphodel,Gatekeeper of Malakir,Gifted Aetherborn",
            "Forest,Tropical Island,Breeding Pool,Yavimaya Coast,Kiora's Follower,Giant Growth,Rabid Bite,Coiling Oracle,Experiment One,Strangleroot Geist,Hydroid Krasis,Managorger Hydra,Rancor",
            "Plains,Plains,Plains,Ancient Den,Basalt Monolith,Eye of Ojer Taq,Hangarback Walker,Steel Overseer,Porcelain Legionnaire,Myr Enforcer,Dispatch,Origin Spellbomb,Cloudgoat Ranger"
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

    // Match harness only. Limit repeated voluntary actions in the same
    // position, regardless of bot. Flag every forced pass for separate analysis.
    private final Map<String, Integer> repeats = new HashMap<>();
    private final Map<UUID, Integer> actions = new HashMap<>();
    private int step = -1;

    private boolean decide(Player player, java.util.function.BooleanSupplier priority) {
        if (step != getState().getStepNum()) {
            repeats.clear();
            actions.clear();
            step = getState().getStepNum();
        }
        String key = player.getId() + getState().getValue(true, this) + player.getManaPool();
        if (repeats.getOrDefault(key, 0) >= 4 || actions.getOrDefault(player.getId(), 0) >= 32) {
            log("GUARD " + player.getName() + " " + getTurnNum() + " " + getTurnStepType());
            player.pass(this);
            return false;
        }
        boolean acted = priority.getAsBoolean();
        if (acted) {
            repeats.merge(key, 1, Integer::sum);
            actions.merge(player.getId(), 1, Integer::sum);
        }
        return acted;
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
                return STRESS ? ((Arena) game).decide(this, () -> super.priority(game)) : super.priority(game);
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
                return STRESS ? ((Arena) game).decide(this, () -> super.priority(game)) : super.priority(game);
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
                return STRESS ? ((Arena) game).decide(this, () -> super.priority(game)) : super.priority(game);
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
        String[] names = (STRESS ? STRESS_LISTS : LISTS)[list].split(",");
        for (int index = 0; index < names.length; index++) {
            String name = names[index];
            boolean land = name.equals(names[0]);
            String group = land ? "basiclands" : name.substring(0, 1).toLowerCase(Locale.ROOT);
            String cardClass = "mage.cards." + group + "." + name.replace(" of the ", " Of The ").replace(" of ", " Of ").replace(" in ", " In ").replace("'", "").replace(" ", "");
            for (int k = 0; k < (index == 0 ? (STRESS ? 12 : 24) : 4); k++) {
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
                int list = n / 10 % (STRESS ? STRESS_LISTS : LISTS).length;
                game.seat(first, seed, list);
                game.seat(first == current ? rival : current, seed + 1, list);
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
