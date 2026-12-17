package mage.client;

import mage.cards.Card;
import mage.game.Game;
import mage.game.combat.CombatGroup;
import mage.game.permanent.Permanent;
import mage.game.stack.Spell;
import mage.game.stack.StackObject;
import mage.player.ai.AiAnalysis;
import mage.players.Player;
import mage.view.CardView;
import mage.view.PermanentView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Captured on the game thread. No live game, player or ability is used during replay. */
final class ExhibitionPosition {
    enum Kind { ATTACK, BLOCK, TARGET, ATTACH, PREVIEW }

    static final class Link {
        final UUID from;
        final UUID to;
        final Kind kind;

        Link(UUID from, UUID to, Kind kind) {
            this.from = from;
            this.to = to;
            this.kind = kind;
        }
    }

    static final class Preview {
        final Set<UUID> sources = new LinkedHashSet<>();
        final List<Link> links = new ArrayList<>();

        Preview(Map<UUID, List<UUID>> assignments) {
            assignments.forEach((from, targets) -> {
                sources.add(from);
                targets.forEach(to -> links.add(new Link(from, to, Kind.PREVIEW)));
            });
        }
    }

    static final class Side {
        final UUID id;
        final String name;
        final int life;
        final List<CardView> library = new ArrayList<>();
        final List<CardView> exile = new ArrayList<>();
        final Set<UUID> faceDown = new HashSet<>();
        final boolean active;
        final List<CardView> hand = new ArrayList<>();
        final List<CardView> creatures = new ArrayList<>();
        final List<CardView> resources = new ArrayList<>();
        final List<CardView> graveyard = new ArrayList<>();

        Side(Game game, Player player, List<Link> links, Map<UUID, CardView> prints) {
            id = player.getId();
            name = player.getName();
            life = player.getLife();
            // Keep each frame's order but reuse printed faces across this duel.
            for (Card card : player.getLibrary().getCards(game)) {
                library.add(prints.computeIfAbsent(card.getId(), key -> new CardView(card)));
            }
            for (Card card : game.getExile().getCardsOwned(game, id)) {
                exile.add(new CardView(card));
                if (card.isFaceDown(game)) {
                    faceDown.add(card.getId());
                }
            }
            active = id.equals(game.getActivePlayerId());
            for (Card card : player.getHand().getCards(game)) {
                hand.add(new CardView(card, game));
            }
            for (Card card : player.getGraveyard().getCards(game)) {
                graveyard.add(new CardView(card));
            }
            Collections.reverse(graveyard); // XMage stores the top card last.
            for (Permanent p : game.getBattlefield().getAllActivePermanents(id)) {
                PermanentView view = new PermanentView(p, null, id, game);
                (p.isCreature(game) ? creatures : resources).add(view);
                if (p.getAttachedTo() != null) {
                    links.add(new Link(p.getId(), p.getAttachedTo(), Kind.ATTACH));
                }
            }
        }
    }

    static final class Item {
        final UUID id;
        final String name;
        final String rule;
        final CardView spell;

        Item(Game game, StackObject item, List<Link> links) {
            id = item.getId();
            spell = item instanceof Spell ? new CardView((Spell) item, game, true) : null;
            name = spell == null ? AiAnalysis.name(game, item.getSourceId()) : spell.getName();
            rule = item.getStackAbility().getRule();
            Set<UUID> targets = new LinkedHashSet<>();
            if (item instanceof Spell) {
                ((Spell) item).getSpellAbilities().forEach(a -> targets.addAll(AiAnalysis.targets(a)));
            } else {
                targets.addAll(AiAnalysis.targets(item.getStackAbility()));
            }
            targets.forEach(to -> links.add(new Link(id, to, Kind.TARGET)));
        }
    }

    final List<Link> links = new ArrayList<>();
    final List<Item> stack = new ArrayList<>();
    final Side[] sides;

    ExhibitionPosition(Game game, Player[] players) {
        this(game, players, new HashMap<>());
    }

    ExhibitionPosition(Game game, Player[] players, Map<UUID, CardView> prints) {
        sides = new Side[]{new Side(game, players[0], links, prints), new Side(game, players[1], links, prints)};
        for (CombatGroup group : game.getCombat().getGroups()) {
            for (UUID attacker : group.getAttackers()) {
                // Combat may outlive its defender. Keep the remaining block links.
                if (group.getDefenderId() != null) {
                    links.add(new Link(attacker, group.getDefenderId(), Kind.ATTACK));
                }
                for (UUID blocker : group.getBlockers()) {
                    links.add(new Link(blocker, attacker, Kind.BLOCK));
                }
            }
        }
        for (StackObject item : game.getStack()) {
            stack.add(new Item(game, item, links));
        }
    }
}
