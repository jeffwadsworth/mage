package mage.client;

import mage.abilities.Ability;
import mage.cards.decks.Deck;
import mage.cards.decks.DeckCardLists;
import mage.cards.decks.importer.DeckImporter;
import mage.cards.repository.CardInfo;
import mage.cards.repository.CardRepository;
import mage.constants.MultiplayerAttackOption;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.game.TwoPlayerDuel;
import mage.game.TwoPlayerMatch;
import mage.game.match.MatchOptions;
import mage.game.match.MatchPlayer;
import mage.game.mulligan.MulliganType;
import mage.game.permanent.Permanent;
import mage.player.ai.AiAnalysis;
import mage.player.ai.ComputerPlayer;
import mage.player.ai.StrategicPlan;
import mage.player.ai.ComputerPlayer7;
import mage.player.ai.ComputerPlayerMCTS;
import mage.players.Player;
import mage.view.CardView;
import java.util.HashMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Private one-game observer. No network game ever implements this interface. */
final class ExhibitionDuel extends TwoPlayerDuel implements AiAnalysis {
    static final String[] PRESETS = {"Red rush", "Green creatures", "Black devotion"};
    private static final String[] LISTS = {
            "Mountain,Lightning Bolt,Shock,Goblin Guide,Goblin Piker,Incinerate,Volcanic Hammer,Fire Elemental,Goblin Chariot,Ember Hauler",
            "Forest,Llanowar Elves,Giant Growth,Elvish Mystic,Rumbling Baloth,Grizzly Bears,Rancor,Leatherback Baloth,Rabid Bite,Centaur Courser",
            "Swamp,Dread Shade,Necropotence,Drudge Skeletons,Vampire Nighthawk,Sign in Blood,Disfigure,Gray Merchant of Asphodel,Gatekeeper of Malakir,Gifted Aetherborn"
    };

    static final class Seat {
        final boolean mad;
        final int skill;
        final String deck;

        final StrategicPlan strategy;

        Seat(boolean mad, int skill, String deck) {
            this(mad, skill, deck, null);
        }

        Seat(boolean mad, int skill, String deck, StrategicPlan strategy) {
            this.strategy = strategy;
            this.mad = mad;
            this.skill = skill;
            this.deck = deck;
        }

        Deck load() throws Exception {
            for (int i = 0; i < PRESETS.length; i++) {
                if (PRESETS[i].equals(deck)) {
                    Deck result = new Deck();
                    for (String name : LISTS[i].split(",")) {
                        CardInfo card = CardRepository.instance.findCard(name);
                        if (card == null) {
                            throw new IllegalArgumentException("Missing card in local database: " + name);
                        }
                        int copies = result.getCards().isEmpty() ? 24 : 4;
                        for (int n = 0; n < copies; n++) {
                            result.getCards().add(card.createCard());
                        }
                    }
                    return result;
                }
            }
            StringBuilder errors = new StringBuilder();
            DeckCardLists list = DeckImporter.importDeckFromFile(deck, errors, false);
            if (errors.length() > 0 || list == null || list.getCards().isEmpty()) {
                throw new IllegalArgumentException("Cannot load " + deck + "\n" + errors);
            }
            return Deck.load(list, false, false);
        }
    }

    static final class Frame {
        final String title;
        final String[] boards;
        final String stack;
        final String moves;
        final String events;
        final boolean automatic;
        final ExhibitionPosition before;
        final ExhibitionPosition after;
        final List<ExhibitionPosition.Preview> previews;

        Frame(String title, String[] boards, String stack, String moves, String events, boolean automatic) {
            this(title, boards, stack, moves, events, automatic, null, null, Collections.emptyList());
        }

        Frame(String title, String[] boards, String stack, String moves, String events, boolean automatic,
              ExhibitionPosition before, ExhibitionPosition after, List<ExhibitionPosition.Preview> previews) {
            this.before = before;
            this.after = after;
            this.previews = previews;
            this.title = title;
            this.boards = boards;
            this.stack = stack;
            this.moves = moves;
            this.events = events;
            this.automatic = automatic;
        }

        @Override
        public String toString() {
            return title;
        }
    }

    private final transient Consumer<Frame> output;
    private final StringBuilder log = new StringBuilder();
    private List<String> scores = Collections.emptyList();
    private final List<ExhibitionPosition.Preview> candidates = new ArrayList<>();
    private ExhibitionPosition before;
    private long snapshotNanos;
    private final transient Map<UUID, CardView> prints = new HashMap<>();
    private final Player[] seats = new Player[2];
    private volatile boolean stopped;

    ExhibitionDuel(Consumer<Frame> output) {
        super(MultiplayerAttackOption.MULTIPLE, RangeOfInfluence.ALL,
                MulliganType.GAME_DEFAULT.getMulligan(0), 60, 20, 7);
        setGameOptions(new mage.game.GameOptions());
        this.output = output;
    }

    void stopWatching() {
        stopped = true;
    }

    void play(Seat first, Seat second) throws Exception {
        MatchOptions options = new MatchOptions("Exhibition", "Two Player Duel", false);
        options.setWinsNeeded(1);
        TwoPlayerMatch match = new TwoPlayerMatch(options);
        for (int i = 0; i < seats.length; i++) {
            Seat seat = i == 0 ? first : second;
            String prefix = i == 0 ? "A / " : "B / ";
            ComputerPlayer bot = seat.mad ? new Mad(prefix + "MAD", seat.skill) : new Monte(prefix + "MC", seat.skill);
            bot.setStrategy(seat.strategy);
            if (seat.strategy != null) {
                log.append(prefix).append(seat.strategy).append('\n');
            }
            Deck deck = seat.load();
            bot.setMatchPlayer(new MatchPlayer(bot, deck, match));
            bot.init(this);
            loadCards(deck.getCards(), bot.getId());
            loadCards(deck.getSideboard(), bot.getId());
            addPlayer(bot, deck);
            seats[i] = bot;
        }
        if (!stopped) {
            setStartingPlayerId(seats[0].getId());
            start(seats[0].getId());
        }
        if (!stopped) {
            snapshot("Game over / " + getWinner(), "", false);
        }
    }

    @Override
    public void evaluated(List<String> rows) {
        scores = rows;
        // Capture before the chosen move leaves the hand or changes combat.
        long start = System.nanoTime();
        before = new ExhibitionPosition(this, seats, prints);
        snapshotNanos = System.nanoTime() - start;
    }

    int candidateCount() {
        return candidates.size();
    }

    @Override
    public void candidate(Map<UUID, List<UUID>> assignments) {
        candidates.add(new ExhibitionPosition.Preview(assignments));
    }

    @Override
    public void informPlayers(String message) {
        log.append(message.replaceAll("<[^>]*>", "")).append('\n');
        super.informPlayers(message);
    }

    private String board(Player player) {
        StringBuilder text = new StringBuilder(player.getName()).append("    Life ").append(player.getLife())
                .append("    Library ").append(player.getLibrary().size())
                .append("    Graveyard ").append(player.getGraveyard().size())
                .append("    Exile ").append(getExile().getCardsOwned(this, player.getId()).size()).append("\n\n");
        text.append("Hand   ").append(player.getHand().getCards(this).stream()
                .map(card -> AiAnalysis.name(this, card.getId())).collect(Collectors.joining(", ")));
        text.append("\n\nBattlefield\n");
        for (Permanent p : getBattlefield().getAllActivePermanents(player.getId())) {
            text.append(p.isTapped() ? "[T]  " : "[ ]  ").append(AiAnalysis.name(this, p.getId()));
            if (p.isCreature(this)) {
                text.append("   ").append(p.getPower().getValue()).append('/').append(p.getToughness().getValue());
                if (p.isAttacking()) {
                    text.append("   attacking");
                }
                getCombat().getGroups().stream().filter(group -> group.getBlockers().contains(p.getId()))
                        .forEach(group -> group.getAttackers().forEach(id ->
                                text.append("   blocking ").append(AiAnalysis.name(this, id))));
            }
            text.append('\n');
        }
        return text.toString();
    }

    private void snapshot(String title, String moves, boolean automatic) {
        for (Player seat : seats) {
            String line = ((ComputerPlayer) seat).takeProjection();
            if (line != null) {
                log.append(seat.getName()).append(" / ").append(line).append('\n');
            }
            String choices = ((ComputerPlayer) seat).takeChoiceNote();
            if (choices != null) {
                log.append(seat.getName()).append(" / ").append(choices).append('\n');
            }
        }
        String stack = getStack().stream().map(o -> o.getName()).collect(Collectors.joining(" / "));
        boolean scored = !moves.isEmpty() && before != null;
        emit(new Frame(title, new String[]{board(seats[0]), board(seats[1])},
                stack.isEmpty() ? "Empty stack" : "Stack / " + stack, moves, log.toString(), automatic,
                scored ? before : null, new ExhibitionPosition(this, seats, prints),
                scored ? new ArrayList<>(candidates) : Collections.emptyList()));
        log.setLength(0);
    }

    void emit(Frame frame) {
        output.accept(frame);
    }

    private boolean decide(Player player, String kind, BooleanSupplier action) {
        if (stopped) {
            end();
            return false;
        }
        scores = Collections.emptyList();
        candidates.clear();
        before = null;
        snapshotNanos = 0;
        long start = System.nanoTime();
        boolean acted = action.getAsBoolean();
        long ms = (System.nanoTime() - start - snapshotNanos) / 1_000_000;
        boolean pass = !acted && kind.equals("Priority");
        String title = "T" + getTurnNum() + "  " + getTurnStepType() + "  /  " + player.getName()
                + "  /  " + (pass ? "Pass" : kind) + "  /  " + ms + " ms";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < scores.size(); i++) {
            text.append(i == 0 ? "Selected   " : "     " + (i + 1) + ".   ").append(scores.get(i)).append('\n');
        }
        if (scores.isEmpty()) {
            text.append(pass ? "Pass priority" : "No scored alternatives. See the game log.");
        } else if (pass && !scores.get(0).endsWith("Pass priority")) {
            text.append("Action unavailable or repeated. Passed instead.");
        }
        snapshot(title, text.toString(), pass && scores.isEmpty() && log.length() == 0);
        if (stopped) {
            end();
        }
        return acted;
    }

    // Superclass copy() drops the wrappers, so simulated choices never enter the viewer.
    private static final class Mad extends ComputerPlayer7 {
        Mad(String name, int skill) {
            super(name, RangeOfInfluence.ALL, skill);
        }

        @Override
        public boolean priority(Game game) {
            return ((ExhibitionDuel) game).decide(this, "Priority", () -> super.priority(game));
        }

        @Override
        public void selectAttackers(Game game, UUID actor) {
            ((ExhibitionDuel) game).decide(this, "Attack", () -> {
                super.selectAttackers(game, actor);
                return true;
            });
        }

        @Override
        public void selectBlockers(Ability source, Game game, UUID actor) {
            ((ExhibitionDuel) game).decide(this, "Block", () -> {
                super.selectBlockers(source, game, actor);
                return true;
            });
        }
    }

    private static final class Monte extends ComputerPlayerMCTS {
        Monte(String name, int skill) {
            super(name, RangeOfInfluence.ALL, skill);
        }

        @Override
        public boolean priority(Game game) {
            return ((ExhibitionDuel) game).decide(this, "Priority", () -> super.priority(game));
        }

        @Override
        public void selectAttackers(Game game, UUID actor) {
            ((ExhibitionDuel) game).decide(this, "Attack", () -> {
                super.selectAttackers(game, actor);
                return true;
            });
        }

        @Override
        public void selectBlockers(Ability source, Game game, UUID actor) {
            ((ExhibitionDuel) game).decide(this, "Block", () -> {
                super.selectBlockers(source, game, actor);
                return true;
            });
        }
    }
}
