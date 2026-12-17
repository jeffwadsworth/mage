package mage.player.ai;

import mage.abilities.ActivatedAbility;
import mage.abilities.ActivatedAbilityImpl;
import mage.abilities.Mode;
import mage.abilities.SpellAbility;
import mage.abilities.effects.ContinuousEffect;
import mage.abilities.effects.Effect;
import mage.abilities.effects.common.continuous.BoostSourceEffect;
import mage.abilities.effects.common.continuous.BoostTargetEffect;
import mage.abilities.effects.common.continuous.GainAbilitySourceEffect;
import mage.abilities.effects.common.continuous.GainAbilityTargetEffect;
import mage.constants.Duration;
import mage.constants.Outcome;
import mage.constants.TimingRule;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.players.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Identify plays for which the ordinary rollout score can hide a wasted action. */
final class PlayImpact {
    final Set<UUID> recipients = new HashSet<>();
    boolean rivalBenefit;
    boolean temporaryPump;
    boolean checkEffect;
    private boolean zero;
    private final Game initial;
    private boolean damageOnly = true;
    private boolean combatOnly = true;
    private boolean pump;
    private int effects;

    PlayImpact(ActivatedAbility ability, Game game, UUID actor) {
        initial = game;
        if (ability instanceof SpellAbility && game.getCard(ability.getSourceId()) != null
                && game.getCard(ability.getSourceId()).isPermanent(game)) {
            return;
        }
        for (UUID id : ability.getModes().getSelectedModes()) {
            inspect(ability.getModes().get(id), ability, game, actor);
        }
        if (effects == 0) {
            inspect(ability.getModes().getMode(), ability, game, actor);
        }
        // A selected nonmana payment lives on the option, not the copied cost
        // (which may still contain its default amount until the spell is cast).
        Integer payment = PriorityNextAction.payment(ability);
        zero = ability.getManaCostsToPay().getVariableCosts().stream().anyMatch(c -> c.getAmount() == 0)
                || Integer.valueOf(0).equals(payment)
                || payment == null && !ability.getCosts().getVariableCosts().isEmpty()
                && ability.getCostsTagMap() != null && Integer.valueOf(0).equals(ability.getCostsTagMap().get("X"));
        checkEffect = zero || effects > 0 && damageOnly;
        temporaryPump = pump && combatOnly && ability instanceof ActivatedAbilityImpl
                && ((ActivatedAbilityImpl) ability).getTiming() == TimingRule.INSTANT
                && (!(ability instanceof SpellAbility) || game.getCard(ability.getSourceId()) != null
                && game.getCard(ability.getSourceId()).isInstant(game));
    }

    private void inspect(Mode mode, ActivatedAbility ability, Game game, UUID actor) {
        if (mode == null) {
            return;
        }
        for (Effect effect : mode.getEffects()) {
            effects++;
            damageOnly &= effect.getOutcome() == Outcome.Damage;
            boolean boost = effect instanceof BoostTargetEffect || effect instanceof BoostSourceEffect;
            boolean grant = effect instanceof GainAbilityTargetEffect || effect instanceof GainAbilitySourceEffect;
            boolean beneficial = (boost || grant) && effect.getOutcome().isGood();
            combatOnly &= beneficial && effect instanceof ContinuousEffect
                    && ((ContinuousEffect) effect).getDuration() == Duration.EndOfTurn;
            if (!beneficial) {
                continue;
            }
            pump |= boost;
            if (effect instanceof BoostSourceEffect || effect instanceof GainAbilitySourceEffect) {
                recipients.add(ability.getSourceId());
            } else {
                mode.getTargets().forEach(t -> recipients.addAll(t.getTargets()));
            }
        }
        for (UUID id : recipients) {
            Permanent p = game.getPermanent(id);
            if (p != null && game.getOpponents(actor, true).contains(p.getControllerId())) {
                rivalBenefit = true;
            }
        }
    }

    // Compare only objects created since the fork by characteristics. Matching
    // each once preserves multiplicity and never masks loss of an existing object.
    private boolean gainedMaterial(Game more, Game less, UUID controller) {
        List<Permanent> created = new ArrayList<>();
        for (Permanent p : less.getBattlefield().getAllActivePermanents(controller)) {
            if (initial.getPermanent(p.getId()) == null) {
                created.add(p);
            }
        }
        for (Permanent p : more.getBattlefield().getAllActivePermanents(controller)) {
            if (initial.getPermanent(p.getId()) != null) {
                Permanent other = less.getPermanent(p.getId());
                if (other == null || !controller.equals(other.getControllerId())) {
                    return true;
                }
                continue;
            }
            int i = 0;
            while (i < created.size() && !equivalent(p, more, created.get(i), less)) {
                i++;
            }
            if (i == created.size()) {
                return true;
            }
            created.remove(i);
        }
        return false;
    }

    private static boolean equivalent(Permanent a, Game left, Permanent b, Game right) {
        return a.isToken() == b.isToken() && a.getName().equals(b.getName())
                && a.getCardType(left).equals(b.getCardType(right))
                && a.getSubtype(left).equals(b.getSubtype(right))
                && a.getPower().getValue() == b.getPower().getValue()
                && a.getToughness().getValue() == b.getToughness().getValue()
                && a.getDamage() == b.getDamage() && a.isTapped() == b.isTapped()
                && a.getColor(left).equals(b.getColor(right))
                && a.getAbilities().getRules().equals(b.getAbilities().getRules())
                && a.getCounters(left).size() == b.getCounters(right).size()
                && a.getCounters(left).entrySet().stream().allMatch(entry ->
                b.getCounters(right).getCount(entry.getKey()) == entry.getValue().getCount());
    }

    boolean requiresProof() {
        return rivalBenefit || temporaryPump || zero;
    }

    boolean needsCheck() {
        return rivalBenefit || temporaryPump || checkEffect;
    }

    // Compare outcomes, not the mana tapped or the spell moving to the graveyard.
    // A trigger creating material or changing life can justify a nominally empty play.
    boolean payoff(Game base, Game result, UUID actor, UUID source) {
        Player me = result.getPlayer(actor);
        if (me.hasWon()) {
            return !base.getPlayer(actor).hasWon();
        }
        if (me.hasLost()) {
            return false;
        }
        if (base.getPlayer(actor).hasLost() || result.getState().getDelayed().size() > base.getState().getDelayed().size()) {
            return true;
        }
        for (Player old : base.getPlayers().values()) {
            UUID id = old.getId();
            boolean own = actor.equals(id);
            if (!own && !base.getOpponents(actor, true).contains(id)) {
                continue;
            }
            Player now = result.getPlayer(id);
            if (now == null || now.hasLost() && !old.hasLost()) {
                return !own;
            }
            int hand = old.getHand().size() - (old.getHand().contains(source) ? 1 : 0);
            int sign = own ? 1 : -1;
            if (sign * (now.getLife() - old.getLife()) > 0 || sign * (now.getHand().size() - hand) > 0
                    || !own && now.getLibrary().size() < old.getLibrary().size()) {
                return true;
            }
            if (own ? gainedMaterial(result, base, id) : gainedMaterial(base, result, id)) {
                return true;
            }
            for (Permanent before : base.getBattlefield().getAllActivePermanents(id)) {
                Permanent after = result.getPermanent(before.getId());
                if (after == null || !id.equals(after.getControllerId())) {
                    // Fresh objects with different IDs were matched above.
                    continue;
                }
                if (own && before.isTapped() && !after.isTapped()
                        || !own && !before.isTapped() && after.isTapped()) {
                    return true;
                }
                if (!own && (after.getDamage() > before.getDamage()
                        || after.getPower().getValue() < before.getPower().getValue()
                        || after.getToughness().getValue() < before.getToughness().getValue()
                        || after.getCounters(result).getCount(mage.counters.CounterType.LOYALTY)
                        < before.getCounters(base).getCount(mage.counters.CounterType.LOYALTY))) {
                    return true;
                }
                // Don't count the proposed temporary bonus as its own payoff.
                if (own && !recipients.contains(before.getId())
                        && (after.getPower().getValue() > before.getPower().getValue()
                        || after.getToughness().getValue() > before.getToughness().getValue())) {
                    return true;
                }
            }
        }
        return false;
    }
}
