package mage.player.ai;

import mage.Mana;
import mage.abilities.costs.common.TapSourceCost;
import mage.abilities.mana.ActivatedManaAbilityImpl;
import mage.cards.Card;
import mage.constants.Zone;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.players.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A bounded forecast, never a substitute for the engine's payment checks. */
final class ManaDevelopment {
    private static final int MAX_POOLS = 64;

    // Paying for an untapped source and accepting a tapped one must not
    // share samples. Capture engine prompts on disposable copies only.
    static void entryChoices(Game initial, UUID actor, List<MCTSNodeNextAction> moves,
                             java.util.function.BooleanSupplier expired) {
        List<MCTSNodeNextAction> alternatives = new ArrayList<>();
        for (MCTSNodeNextAction original : moves) {
            PriorityNextAction move = (PriorityNextAction) original;
            if (!(move.ability() instanceof mage.abilities.PlayLandAbility) || expired.getAsBoolean()) {
                continue;
            }
            Card card = initial.getCard(move.ability().getSourceId());
            if (card == null || card.getAbilities().stream()
                    .noneMatch(mage.abilities.common.AsEntersBattlefieldAbility.class::isInstance)) {
                continue;
            }
            List<List<String>> paths = new ArrayList<>();
            paths.add(Collections.emptyList());
            for (int i = 0; i < paths.size() && i < 4 && !expired.getAsBoolean(); i++) {
                Game sim = initial.createSimulationForAI();
                sim.setGameOptions(initial.getOptions().copy());
                MCTSPlayer player = (MCTSPlayer) sim.getPlayer(actor);
                ResolutionChoices entry = new ResolutionChoices(card.getId(), sim.getTurnNum(), paths.get(i), paths);
                player.resolution = entry;
                if (!move.apply(player, sim, false) || !entry.hasAnswers()) {
                    break;
                }
                if (i == 0) {
                    move.resolution = entry.replay();
                } else if (moves.size() + alternatives.size() < MCTSNextActionFactory.MAX_ACTIONS) {
                    alternatives.add(new PriorityNextAction(actor, move.ability(), move.costChoice, entry.replay()));
                }
            }
        }
        moves.addAll(alternatives);
    }

    static final class Capacity {
        private Set<Mana> pools = Collections.singleton(new Mana());
        private int total;

        Capacity(Game game, UUID actor, boolean readyOnly) {
            for (Permanent source : game.getBattlefield().getAllActivePermanents(actor)) {
                if (readyOnly && source.isTapped()) {
                    continue;
                }
                Set<Mana> alternatives = new LinkedHashSet<>();
                for (ActivatedManaAbilityImpl ability : source.getAbilities(game).getActivatedManaAbilities(Zone.BATTLEFIELD)) {
                    // Exclude filters, sacrifices and conditional inputs from reliable income.
                    if (!ability.getManaCosts().isEmpty() || ability.getCosts().stream()
                            .anyMatch(cost -> !(cost instanceof TapSourceCost))) {
                        continue;
                    }
                    if (readyOnly && source.isCreature(game) && source.hasSummoningSickness()) {
                        continue;
                    }
                    for (Mana output : ability.getNetMana(game)) {
                        if (output.count() > 0 && !(output instanceof mage.ConditionalMana)) {
                            alternatives.add(output);
                        }
                    }
                }
                if (alternatives.isEmpty()) {
                    continue;
                }
                // Choose exactly one output per permanent, including dual lands.
                Set<Mana> next = new LinkedHashSet<>();
                outer:
                for (Mana pool : pools) {
                    for (Mana output : alternatives) {
                        Mana combined = pool.copy();
                        combined.add(output);
                        next.add(combined);
                        if (next.size() >= MAX_POOLS) {
                            break outer;
                        }
                    }
                }
                pools = next;
            }
            total = pools.stream().mapToInt(Mana::count).max().orElse(0);
        }

        // One additional land drop after untapping. Use only known, simple
        // outputs from our hand. Never assume the next draw fixes a color.
        boolean unlocksNextTurn(Game game, Player player, List<Mana> costs) {
            for (Card card : player.getHand().getCards(game)) {
                if (!card.isLand(game)) {
                    continue;
                }
                for (ActivatedManaAbilityImpl ability : card.getAbilities().getActivatedManaAbilities(Zone.BATTLEFIELD)) {
                    if (!(ability instanceof mage.abilities.mana.BasicManaAbility) || !ability.getManaCosts().isEmpty() || ability.getCosts().stream()
                            .anyMatch(cost -> !(cost instanceof TapSourceCost))) {
                        continue;
                    }
                    for (Mana output : ability.getNetMana(null)) {
                        if (output instanceof mage.ConditionalMana || output.count() != 1) {
                            continue;
                        }
                        for (Mana pool : pools) {
                            Mana next = pool.copy();
                            next.add(output);
                            for (Mana cost : costs) {
                                if (cost.enough(next)) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
            return false;
        }

        int missing(Iterable<Mana> options) {
            int best = Integer.MAX_VALUE;
            for (Mana cost : options) {
                for (Mana pool : pools) {
                    int colors = Math.max(0, cost.getWhite() - pool.getWhite())
                            + Math.max(0, cost.getBlue() - pool.getBlue())
                            + Math.max(0, cost.getBlack() - pool.getBlack())
                            + Math.max(0, cost.getRed() - pool.getRed())
                            + Math.max(0, cost.getGreen() - pool.getGreen());
                    int specific = Math.max(0, colors - pool.getAny())
                            + Math.max(0, cost.getColorless() - pool.getColorless());
                    best = Math.min(best, Math.max(specific, cost.count() - pool.count()));
                    if (best == 0) {
                        return 0;
                    }
                }
            }
            return best;
        }
    }

    private final UUID actor;
    private final Capacity baseline;
    private final Capacity ready;
    private final List<Need> needs = new ArrayList<>();

    private static final class Need {
        final UUID id;
        final List<Mana> options;
        final int gap;
        final boolean response;

        Need(Card card, Capacity baseline, Game game) {
            id = card.getId();
            options = new ArrayList<>(card.getManaCost().getOptions(false));
            gap = baseline.missing(options);
            response = gap == 0 && card.isInstant(game);
        }
    }

    ManaDevelopment(Game game, Player player) {
        actor = player.getId();
        baseline = new Capacity(game, actor, false);
        for (Card card : player.getHand().getCards(game)) {
            if (!card.isLand(game) && card.getManaValue() > 0) {
                needs.add(new Need(card, baseline, game));
            }
        }
        ready = needs.stream().anyMatch(n -> n.response) ? new Capacity(game, actor, true) : null;
    }

    // Compare the same known spells on each branch. Future untaps restore
    // tapped lands. Reward a second follow-up less than the best one.
    double progress(Game game) {
        Capacity future = new Capacity(game, actor, false);
        double best = 0, second = 0;
        for (Need need : needs) {
            if (need.gap == 0 || !game.getPlayer(actor).getHand().contains(need.id)) {
                continue;
            }
            int gap = future.missing(need.options);
            if (gap < need.gap) {
                double value = gap == 0 ? 0.040 : 0.008;
                if (gap == 1 && future.unlocksNextTurn(game, game.getPlayer(actor), need.options)) {
                    value = 0.026;
                }
                second = Math.max(second, Math.min(best, value));
                best = Math.max(best, value);
            }
        }
        // Early source development remains useful before the next draw.
        int growth = Math.min(4, future.total) - Math.min(4, baseline.total);
        return Math.max(-0.04, Math.min(0.075, 0.016 * growth + best + second / 2));
    }

    double responseCost(Game paid) {
        Capacity remaining = null;
        for (Need need : needs) {
            if (!need.response || !paid.getPlayer(actor).getHand().contains(need.id)) {
                continue;
            }
            if (remaining == null) {
                remaining = new Capacity(paid, actor, true);
            }
            if (ready.missing(need.options) == 0 && remaining.missing(need.options) > 0) {
                return 0.012;
            }
        }
        return 0;
    }
}
