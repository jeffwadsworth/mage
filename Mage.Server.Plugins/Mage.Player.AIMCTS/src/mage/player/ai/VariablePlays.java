package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.costs.common.TapSourceCost;
import mage.abilities.effects.common.continuous.BoostTargetEffect;
import mage.abilities.effects.common.continuous.GainAbilityTargetEffect;
import mage.abilities.mana.ManaAbility;
import mage.cards.Card;
import mage.constants.Zone;
import mage.game.Game;
import mage.game.permanent.Permanent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Compare resolved mana variants against the same target. Never infer
 * dominance merely from a larger X or the text of an ability. */
final class VariablePlays {
    private final List<Result> results = new ArrayList<>();

    static int order(PriorityNextAction move) {
        if (move.isPass()) {
            return 0;
        }
        ActivatedAbility ability = move.ability();
        if (MaterialReview.noExpenditure(ability)) {
            return Integer.MIN_VALUE;
        }
        return ability.getManaCostsToPay().getVariableCosts().isEmpty() ? 0
                : -Math.max(0, ability.getManaCostsToPay().getVariableCosts().get(0).getAmount());
    }

    private static final class Result {
        final PriorityNextAction move;
        final UUID target;
        final int power;
        final int toughness;
        final int x;
        final Set<UUID> followUps;
        final Set<UUID> tappedCreatures;
        boolean flexibleFollowUp;
        final Set<String> abilities;

        Result(PriorityNextAction move, UUID id, Permanent creature, Game game, UUID actor) {
            this.move = move;
            target = id;
            // For direct damage, compare actual life lost after replacements.
            power = creature == null ? -game.getPlayer(id).getLife() : creature.getPower().getValue();
            toughness = creature == null ? 0 : creature.getToughness().getValue();
            x = -order(move);
            abilities = new HashSet<>();
            if (creature != null) {
                creature.getAbilities(game).forEach(a -> abilities.add(a.getRule()));
            }
            followUps = new HashSet<>();
            tappedCreatures = new HashSet<>();
            ManaDevelopment.Capacity ready = new ManaDevelopment.Capacity(game, actor, true);
            for (Card card : game.getPlayer(actor).getHand().getCards(game)) {
                if (!card.isLand(game) && ready.missing(card.getManaCost().getOptions(false)) == 0) {
                    followUps.add(card.getId());
                    flexibleFollowUp |= !card.getManaCost().getVariableCosts().isEmpty();
                }
            }
            for (Permanent source : game.getBattlefield().getAllActivePermanents(actor)) {
                if (source.isCreature(game) && source.isTapped()) {
                    tappedCreatures.add(source.getId());
                }
                for (ActivatedAbility a : source.getAbilities(game).getActivatedAbilities(Zone.BATTLEFIELD)) {
                    if (!(a instanceof ManaAbility) && !(a.hasTapCost() && source.isTapped())
                            && !a.getManaCosts().isEmpty() && ready.missing(a.getManaCosts().getOptions(false)) == 0) {
                        followUps.add(a.getId());
                        flexibleFollowUp |= !a.getManaCosts().getVariableCosts().isEmpty() || !a.hasTapCost();
                    }
                }
            }
        }

        boolean betterThan(Result other) {
            Ability a = move.ability(), b = other.move.ability();
            return x > other.x && target.equals(other.target)
                    && a.getOriginalId().equals(b.getOriginalId()) && a.getSourceId().equals(b.getSourceId())
                    && abilities.equals(other.abilities)
                    && power >= other.power && toughness >= other.toughness
                    && (power > other.power || toughness > other.toughness)
                    && other.tappedCreatures.containsAll(tappedCreatures)
                    // Retain options that might pay a second cost or increase another X.
                    && !other.flexibleFollowUp && other.followUps.size() <= 1
                    && followUps.containsAll(other.followUps);
        }
    }

    void observe(PriorityNextAction move, Game initial, Game after, Permanent target, UUID actor) {
        ActivatedAbility a = move.ability();
        Set<UUID> targets = AiAnalysis.targets(a);
        if (targets.size() != 1 || a.getManaCostsToPay().getVariableCosts().size() != 1 || a.isModal()
                || move.resolution != null || move.costChoice != null
                || a.getCosts().stream().anyMatch(c -> !(c instanceof TapSourceCost))
                || after.getPlayer(actor).getLife() != initial.getPlayer(actor).getLife()
                || after.getPlayer(actor).getManaPool().count() != 0) {
            return;
        }
        UUID id = targets.iterator().next();
        if (target == null) {
            if (!initial.getOpponents(actor, true).contains(id) || after.getPlayer(id) == null
                    || a.getEffects().size() != 1
                    || a.getEffects().get(0).getClass() != mage.abilities.effects.common.DamageTargetEffect.class) {
                return;
            }
        } else if (!target.isCreature(after) || !actor.equals(target.getControllerId())
                || !actor.equals(initial.getActivePlayerId())
                || !initial.getTurnStepType().isBefore(mage.constants.PhaseStep.COMBAT_DAMAGE)
                || a.getEffects().stream().anyMatch(e -> !(e instanceof BoostTargetEffect || e instanceof GainAbilityTargetEffect))) {
            return;
        }
        results.add(new Result(move, id, target, after, actor));
    }

    boolean dominated(MCTSNodeNextAction move) {
        for (Result sample : results) {
            if (sample.move == move) {
                return results.stream().anyMatch(other -> other.betterThan(sample));
            }
        }
        return false;
    }
}
