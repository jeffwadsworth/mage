package mage.player.ai;

import mage.MageItem;
import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.cards.Card;
import mage.constants.Outcome;
import mage.constants.Zone;
import mage.filter.FilterCard;
import mage.filter.FilterPermanent;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.players.Player;
import mage.target.Target;

import java.io.Serializable;
import java.util.*;

/** Per-seat search limits. A null plan retains the original engine for comparisons. */
public final class StrategicPlan implements Serializable {
    private static final long serialVersionUID = 1L;
    public final int turns;
    public final int actions;
    public final int candidates;
    public final int seconds;
    public final boolean resources;
    public final boolean continuity;

    /** Standalone server opt-in. Other deployments retain their existing clocks. */
    public static StrategicPlan serverDefaults() {
        return Boolean.getBoolean("xmage.ai.planning")
                ? new StrategicPlan(3, 8, 10, 6, true, true) : null;
    }

    public StrategicPlan(int turns, int actions, int candidates, int seconds, boolean resources, boolean continuity) {
        this.turns = Math.max(1, Math.min(3, turns));
        this.actions = Math.max(1, Math.min(12, actions));
        this.candidates = Math.max(1, Math.min(20, candidates));
        this.seconds = Math.max(1, Math.min(15, seconds));
        this.resources = resources;
        this.continuity = continuity;
    }

    @Override
    public String toString() {
        return "Planning up to " + turns + " turns, " + actions + " actions, " + candidates
                + " library candidates, " + seconds + "s per turn, resource evaluation " + resources
                + ", remember choices " + continuity;
    }

    public static void sampleHidden(UUID actor, Player player, Game sim) {
        Card top = player.isTopCardRevealed() && player.getLibrary().hasCards()
                ? player.getLibrary().removeFromTop(sim) : null;
        Set<Card> hidden = new LinkedHashSet<>();
        if (!actor.equals(player.getId())) {
            for (Card card : player.getHand().getCards(sim)) {
                if (sim.getState().getRevealed().getCard(card.getId(), sim) == null) {
                    hidden.add(card);
                }
            }
        }
        for (Card card : hidden) {
            player.getHand().remove(card.getId());
        }
        player.getLibrary().addAll(hidden, sim);
        player.getLibrary().shuffle();
        for (int i = 0; i < hidden.size(); i++) {
            Card card = player.getLibrary().drawFromTop(sim);
            card.setZone(Zone.HAND, sim);
            player.getHand().add(card);
        }
        if (top != null) {
            player.getLibrary().putOnTop(top, sim);
        }
    }

    /** Recompute links from accessible objects. A target filter is evidence of potential
     * synergy, never proof that an ability can be paid for or will resolve. */
    private static final class Options {
        final Game game;
        final Player player;
        final List<Ability> payments = new ArrayList<>();
        final List<Ability> outlets = new ArrayList<>();
        int ready;
        int sources;

        Options(Game game, Player player) {
            this(game, player, false);
        }

        Options(Game game, Player player, boolean publicOnly) {
            this.game = game;
            this.player = player;
            for (Permanent p : game.getBattlefield().getAllActivePermanents(player.getId())) {
                if (!p.getAbilities(game).getActivatedManaAbilities(Zone.BATTLEFIELD).isEmpty()) {
                    sources++;
                    if (!p.isTapped() && (!p.isCreature(game) || !p.hasSummoningSickness())) {
                        ready++;
                    }
                }
                scan(p);
            }
            if (publicOnly) {
                return;
            }
            for (Card card : player.getHand().getCards(game)) {
                if (card.getManaValue() <= sources + 1) {
                    scan(card);
                }
            }
        }

        void scan(Card card) {
            for (Ability a : card.getAbilities(game)) {
                if (!(a instanceof ActivatedAbility) || a.getZone() != Zone.BATTLEFIELD && a.getZone() != Zone.HAND) {
                    continue;
                }
                if (!a.getCosts().getTargets().isEmpty()) {
                    payments.add(a);
                }
                if (!a.getTargets().isEmpty() && a.getEffects().getOutcome(a).isGood()) {
                    outlets.add(a);
                }
            }
        }

        // Match resources against the actual costs, including combinations where the
        // same card is useful both before and after changing zones.
        int readyPayments() {
            int count = 0;
            for (Ability a : payments) {
                boolean supported = true;
                for (Target t : a.getCosts().getTargets()) {
                    if (t.getZone() != Zone.BATTLEFIELD || !(t.getFilter() instanceof FilterPermanent)) {
                        supported = false;
                        break;
                    }
                    int found = 0;
                    for (Permanent p : game.getBattlefield().getAllActivePermanents(player.getId())) {
                        if (!p.getId().equals(a.getSourceId())
                                && ((FilterPermanent) t.getFilter()).match(p, player.getId(), a, game)) {
                            found++;
                        }
                    }
                    if (found < Math.max(1, t.getMinNumberOfTargets())) {
                        supported = false;
                        break;
                    }
                }
                if (supported && ++count == 2) {
                    break;
                }
            }
            return count;
        }

        boolean links(Ability a, Card card, Zone zone) {
            for (Target target : a.getTargets()) {
                if (target.getZone() == zone && target.getFilter() instanceof FilterCard
                        && ((FilterCard) target.getFilter()).match(card, player.getId(), a, game)) {
                    return true;
                }
            }
            return false;
        }

        int access(Card card, Zone zone) {
            int weight = Math.min(8, card.getManaValue());
            for (Ability outlet : outlets) {
                if (!card.getId().equals(outlet.getSourceId()) && links(outlet, card, zone)) {
                    return 20 + 10 * weight;
                }
            }
            // A zone can also offer direct actions without an external enabler.
            if (!card.getAbilities(game).getActivatedAbilities(zone).isEmpty()) {
                return 12 + 3 * weight;
            }
            return 0;
        }

        int acquire(Card card) {
            int cost = card.getManaValue();
            int value = cost <= ready ? 36 : cost <= sources + 1 ? 18 : 0;
            // If a card is expensive but can be used through a different zone,
            // compare that route against the cost of casting it normally.
            if (cost > sources && !payments.isEmpty()) {
                value += access(card, Zone.GRAVEYARD) / 2;
            }
            for (Card held : player.getHand().getCards(game)) {
                if (held.getName().equals(card.getName())) {
                    value -= 12;
                    break;
                }
            }
            return value + synergy(card);
        }

        int synergy(Card card) {
            int best = 0;
            for (Ability a : card.getAbilities(game)) {
                if (!(a instanceof ActivatedAbility) || !a.getEffects().getOutcome(a).isGood()) {
                    continue;
                }
                for (Card other : player.getGraveyard().getCards(game)) {
                    if (links(a, other, Zone.GRAVEYARD)) {
                        best = Math.max(best, 40 + Math.min(8, other.getManaValue()) * 4);
                    }
                }
            }
            return best;
        }

        int threat(Card card) {
            int cost = card.getManaValue();
            return directValue(card) + (cost <= sources + 1 ? 16 : 0);
        }

        int directValue(Card card) {
            return 4 * Math.min(card.getManaValue(), 8) + synergy(card);
        }

        int release(Card card) {
            int loss = card.getManaValue();
            if (card instanceof Permanent) {
                Permanent p = (Permanent) card;
                loss += Math.max(0, p.getPower().getValue()) + Math.max(0, p.getToughness().getValue()) / 2;
                if (!p.isTapped() && !p.getAbilities(game).getActivatedManaAbilities(Zone.BATTLEFIELD).isEmpty()) {
                    loss += 3;
                }
            } else if (loss > sources + 1) {
                loss = 1;
            }
            return access(card, Zone.GRAVEYARD) - 6 * loss;
        }
    }

    /** Only inspect the acting seat's hand and public zones. Discount redundant links. */
    public int potential(Game game, Player player) {
        if (!resources) {
            return 0;
        }
        Options options = new Options(game, player);
        int best = 0;
        int next = 0;
        for (Card card : player.getGraveyard().getCards(game)) {
            int benefit = options.access(card, Zone.GRAVEYARD);
            next = Math.max(next, Math.min(best, benefit));
            best = Math.max(best, benefit);
        }
        for (Card card : game.getExile().getCardsOwned(game, player.getId())) {
            if (!card.isFaceDown(game)) {
                int benefit = options.access(card, Zone.EXILED);
                next = Math.max(next, Math.min(best, benefit));
                best = Math.max(best, benefit);
            }
        }
        int score = best + next / 4 + 12 * options.readyPayments();
        int affordable = 0;
        for (Card card : player.getHand().getCards(game)) {
            if (card.getManaValue() > 0 && card.getManaValue() <= options.ready) {
                affordable++;
            }
        }
        return score + 4 * Math.min(3, affordable);
    }

    /** Preserve the engine's legal and desirable/undesirable partitions. */
    static void rankRevealed(Game game, Player player, List<MageItem> items) {
        if (items.size() < 2 || items.stream().anyMatch(i -> !(i instanceof Card)
                || !game.getOpponents(player.getId(), true).contains(((Card) i).getOwnerId())
                || game.getState().getRevealed().getCard(i.getId(), game) == null)) {
            return;
        }
        Options options = new Options(game, player);
        items.sort(Comparator.comparingInt(i -> -options.directValue((Card) i)));
    }

    public void prioritize(Game game, Player player, Target target, Outcome outcome, List<MageItem> items, UUID intended, String exchanged) {
        if (resources && items.size() > 1 && target.getMaxNumberOfTargets() == 1
                && (target.getZone() == Zone.HAND || target.getZone() == Zone.GRAVEYARD)
                && items.get(0) instanceof Card) {
            UUID owner = ((Card) items.get(0)).getOwnerId();
            boolean rival = game.getOpponents(player.getId(), true).contains(owner);
            boolean grave = target.getZone() == Zone.GRAVEYARD;
            if ((rival || grave && player.getId().equals(owner) && outcome.isGood())
                    && items.stream().allMatch(i -> i instanceof Card && owner.equals(((Card) i).getOwnerId())
                    && (grave || game.getState().getRevealed().getCard(i.getId(), game) != null))) {
                Options publicBoard = new Options(game, game.getPlayer(owner), true);
                Map<UUID, Integer> scores = new HashMap<>();
                for (MageItem item : items) {
                    scores.put(item.getId(), publicBoard.threat((Card) item));
                }
                items.sort(Comparator.comparingInt(i -> -scores.get(i.getId())));
                return;
            }
        }
        boolean acquire = target.getZone() == Zone.LIBRARY;
        if (!resources || items.size() < 2 || (!acquire && outcome != Outcome.Discard && outcome != Outcome.Sacrifice)) {
            return;
        }
        Options options = new Options(game, player);
        Map<UUID, Integer> weights = new HashMap<>();
        Map<String, Integer> byName = new HashMap<>();
        for (MageItem item : items) {
            if (!(item instanceof Card) || !player.getId().equals(((Card) item).getOwnerId())) {
                return;
            }
            Card card = (Card) item;
            // Score each distinct library face once, independent of shuffle order.
            if (acquire && byName.containsKey(card.getName())) {
                weights.put(card.getId(), byName.get(card.getName()));
                continue;
            }

            int weight = acquire ? options.acquire(card) : options.release(card);
            if (acquire && card.getName().equals(exchanged)) {
                weight -= 120;
            }
            if (!acquire && card.getId().equals(intended)) {
                weight -= 20;
            }
            byName.put(card.getName(), weight);
            weights.put(item.getId(), weight);
        }
        items.sort(Comparator.comparingInt(item -> -weights.getOrDefault(item.getId(), -10000)));
    }
}
