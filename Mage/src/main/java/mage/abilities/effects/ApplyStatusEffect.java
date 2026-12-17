package mage.abilities.effects;

import mage.abilities.Ability;
import mage.abilities.keyword.MenaceAbility;
import mage.constants.*;
import mage.counters.AbilityCounter;
import mage.counters.BoostCounter;
import mage.counters.Counter;
import mage.counters.CounterType;
import mage.game.Game;
import mage.game.permanent.Permanent;

import java.util.List;

/**
 * @author BetaSteward_at_googlemail.com
 * <p>
 * Applies ability counters and suspected status, and creates ordered modifiers for layer 7c.
 */
public class ApplyStatusEffect extends ContinuousEffectImpl {

    ApplyStatusEffect() {
        super(Duration.EndOfGame, Outcome.BoostCreature);
    }

    private ApplyStatusEffect(ApplyStatusEffect effect) {
        super(effect);
    }

    @Override
    public boolean apply(Game game, Ability source) {
        return false;
    }

    @Override
    public boolean apply(Layer layer, SubLayer sublayer, Ability source, Game game) {
        if (layer == Layer.AbilityAddingRemovingEffects_6) {
            for (Permanent permanent : game.getBattlefield().getAllActivePermanents()) {
                for (AbilityCounter counter : permanent.getCounters(game).getAbilityCounters()) {
                    for (int i = 0; i < counter.getCount(); i++) {
                        permanent.addAbility(counter.getAbility(), source == null ? permanent.getId() : source.getSourceId(), game);
                    }
                }
                if (permanent.isSuspected()) {
                    permanent.addAbility(new MenaceAbility(false), source == null ? permanent.getId() : source.getSourceId(), game);
                }
            }
        }
        return true;
    }

    static void addModifiers(List<ContinuousEffect> pending, Game game) {
        for (Permanent permanent : game.getBattlefield().getAllActivePermanents()) {
            if (permanent.isCreature(game)) {
                for (BoostCounter counter : permanent.getCounters(game).getBoostCounters()) {
                    pending.add(new CounterModifier(permanent, counter,
                            counter.getPower() * counter.getCount(), counter.getToughness() * counter.getCount()));
                }
            }
            if (permanent.hasSubtype(SubType.EQUIPMENT, game)) {
                Counter hone = permanent.getCounters(game).get(CounterType.HONE.getName());
                if (hone != null && hone.getCount() > 0) {
                    Permanent equipped = game.getPermanent(permanent.getAttachedTo());
                    if (equipped != null && equipped.isCreature(game)) {
                        pending.add(new CounterModifier(equipped, hone, hone.getCount(), 0));
                    }
                }
            }
        }
    }

    // Ephemeral 7c effect. It has a counter timestamp and no source ability.
    static final class CounterModifier extends ContinuousEffectImpl {
        private final Permanent creature;
        private final int power;
        private final int toughness;

        CounterModifier(Permanent creature, Counter counter, int power, int toughness) {
            super(Duration.EndOfGame, Layer.PTChangingEffects_7, SubLayer.ModifyPT_7c, Outcome.BoostCreature);
            this.creature = creature;
            this.power = power;
            this.toughness = toughness;
            setOrder(counter.getTimestamp());
        }

        private CounterModifier(CounterModifier other) {
            super(other);
            creature = other.creature;
            power = other.power;
            toughness = other.toughness;
        }

        @Override
        public CounterModifier copy() {
            return new CounterModifier(this);
        }

        @Override
        public boolean apply(Game game, Ability source) {
            creature.addPower(power);
            creature.addToughness(toughness);
            return true;
        }
    }

    @Override
    public boolean hasLayer(Layer layer) {
        return layer == Layer.AbilityAddingRemovingEffects_6;
    }

    @Override
    public ApplyStatusEffect copy() {
        return new ApplyStatusEffect(this);
    }
}
