package org.mage.test.cards.continuous;

import mage.abilities.Ability;
import mage.abilities.common.SimpleActivatedAbility;
import mage.abilities.costs.common.TapSourceCost;
import mage.abilities.effects.ContinuousEffect;
import mage.abilities.effects.ContinuousEffectImpl;
import mage.abilities.effects.ContinuousEffects;
import mage.cards.CardSetInfo;
import mage.cards.g.GrizzlyBears;
import mage.constants.*;
import mage.counters.CounterType;
import mage.filter.FilterPermanent;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.game.permanent.PermanentCard;
import org.junit.Test;
import org.mage.test.serverside.base.CardTestPlayerBase;

import java.util.*;

import static mage.constants.Layer.*;
import static mage.constants.SubLayer.*;
import static org.junit.Assert.assertEquals;

/** Exercise the actual layer dispatcher without relying on a particular card's dependencies. */
public class LayerOrderingTest extends CardTestPlayerBase {

    private ContinuousEffects effects = new ContinuousEffects();
    private final List<String> trace = new ArrayList<>();

    private class Probe extends ContinuousEffectImpl {
        final String label;
        final Set<UUID> waitsFor = new HashSet<>();
        Runnable action = () -> {};

        Probe(String label, SubLayer step) {
            super(Duration.EndOfTurn, PTChangingEffects_7, step, Outcome.Benefit);
            this.label = label;
            Ability source = new SimpleActivatedAbility(this, new TapSourceCost());
            source.setSourceId(UUID.randomUUID());
            source.setControllerId(playerA.getId());
            effects.addEffect(this, source);
        }

        @Override
        public Set<UUID> isDependentTo(List<ContinuousEffect> candidates) {
            Set<UUID> result = new HashSet<>();
            for (ContinuousEffect candidate : candidates) {
                if (waitsFor.contains(candidate.getId())) {
                    result.add(candidate.getId());
                }
            }
            return result;
        }

        @Override
        public boolean apply(Game game, Ability source) {
            trace.add(label);
            action.run();
            return true;
        }

        @Override
        public Probe copy() {
            throw new UnsupportedOperationException();
        }
    }

    @Test
    public void dependencyOverridesTimestampOnlyWithinTheSameSublayer() {
        List<String> expected = new ArrayList<>();
        for (SubLayer step : Arrays.asList(CharacteristicDefining_7a, SetPT_7b, ModifyPT_7c, SwitchPT_e)) {
            Probe first = new Probe(step + " first", step);
            Probe second = new Probe(step + " second", step);
            Probe third = new Probe(step + " third", step);
            Probe last = new Probe(step + " last", step);
            first.waitsFor.add(third.getId());
            last.waitsFor.add(first.getId());
            expected.addAll(Arrays.asList(second.label, third.label, first.label, last.label));
        }
        effects.apply(currentGame);
        assertEquals(expected, trace);
    }

    @Test
    public void ignoreDependenciesAcrossSublayersAndRecheckAfterEachEffect() {
        Probe modifier = new Probe("modify", ModifyPT_7c);
        Probe first = new Probe("first", SetPT_7b);
        Probe second = new Probe("second", SetPT_7b);
        Probe third = new Probe("third", SetPT_7b);
        first.waitsFor.add(modifier.getId());
        first.action = () -> second.waitsFor.add(third.getId());
        effects.apply(currentGame);
        assertEquals(Arrays.asList("first", "third", "second", "modify"), trace);
    }

    @Test
    public void cycleUsesTimestampWhileAnOutsideEffectStillWaits() {
        Probe outside = new Probe("outside", ModifyPT_7c);
        Probe a = new Probe("A", ModifyPT_7c);
        Probe b = new Probe("B", ModifyPT_7c);
        Probe c = new Probe("C", ModifyPT_7c);
        outside.waitsFor.add(c.getId());
        a.waitsFor.add(b.getId());
        b.waitsFor.add(c.getId());
        c.waitsFor.add(a.getId());
        effects.apply(currentGame);
        assertEquals(Arrays.asList("A", "B", "C", "outside"), trace);
    }

    @Test
    public void successfulPartSurvivesSourceLossOnlyForThisCalculation() {
        new Probe("multi", null) {
            @Override
            public boolean hasLayer(Layer layer) {
                return layer == TypeChangingEffects_4 || layer == ColorChangingEffects_5
                        || layer == AbilityAddingRemovingEffects_6 || layer == PlayerEffects;
            }

            @Override
            public boolean apply(Layer layer, SubLayer step, Ability source, Game game) {
                trace.add(layer.name());
                effects.getLayeredEffectAbilities(this).clear();
                return true;
            }
        };
        effects.apply(currentGame);
        assertEquals(Arrays.asList(TypeChangingEffects_4.name(), ColorChangingEffects_5.name(),
                AbilityAddingRemovingEffects_6.name(), PlayerEffects.name()), trace);
        trace.clear();
        effects.apply(currentGame);
        assertEquals(Collections.emptyList(), trace);
    }

    @Test
    public void continuationBetweenPowerToughnessSublayers() {
        new Probe("multi", null) {
            @Override
            public boolean apply(Layer layer, SubLayer step, Ability source, Game game) {
                if (step == SetPT_7b || step == ModifyPT_7c) {
                    trace.add(step.name());
                    effects.getLayeredEffectAbilities(this).clear();
                    return true;
                }
                return false;
            }
        };
        effects.apply(currentGame);
        assertEquals(Arrays.asList(SetPT_7b.name(), ModifyPT_7c.name()), trace);
    }

    private Permanent createBear() {
        UUID owner = playerA.getId();
        Permanent bear = new PermanentCard(new GrizzlyBears(owner,
                new CardSetInfo("Grizzly Bears", "10E", "268", Rarity.COMMON)), owner, currentGame);
        currentGame.getBattlefield().addPermanent(bear);
        return bear;
    }

    @Test
    public void sameObjectsEvenWhenTheirTypeChangesAndFilterNoLongerMatches() {
        setStopAt(1, PhaseStep.PRECOMBAT_MAIN);
        execute();
        Permanent bear = createBear();
        FilterPermanent creatures = new FilterPermanent();
        creatures.add(CardType.CREATURE.getPredicate());
        new Probe("multi", null) {
            @Override
            public boolean hasLayer(Layer layer) {
                return layer == TypeChangingEffects_4 || layer == ColorChangingEffects_5;
            }

            @Override
            public boolean apply(Layer layer, SubLayer step, Ability source, Game game) {
                List<Permanent> objects = game.getBattlefield().getActivePermanents(
                        creatures, source.getControllerId(), source, game);
                trace.add(layer.name() + "=" + objects.size());
                if (layer == TypeChangingEffects_4) {
                    bear.removeAllCardTypes(game);
                }
                return true;
            }
        };
        effects.apply(currentGame);
        effects.apply(currentGame);
        assertEquals(Arrays.asList("TypeChangingEffects_4=1", "ColorChangingEffects_5=1",
                "TypeChangingEffects_4=0", "ColorChangingEffects_5=0"), trace);
    }

    @Test
    public void countersUseTheLatestTimestampOfTheirKindInSevenC() {
        effects = currentGame.getContinuousEffects();
        Permanent bear = createBear();
        Ability source = bear.getSpellAbility();
        bear.addCounters(CounterType.P1P1.createInstance(), playerA.getId(), source, currentGame);
        Probe observer = new Probe("observe", ModifyPT_7c);
        observer.action = () -> trace.add(Integer.toString(bear.getPower().getValue()));
        effects.apply(currentGame);
        assertEquals(Arrays.asList("observe", "3"), trace);

        bear.getPower().resetToBaseValue();
        bear.getToughness().resetToBaseValue();
        trace.clear();
        bear.addCounters(CounterType.P1P1.createInstance(), playerA.getId(), source, currentGame);
        effects.apply(currentGame);
        assertEquals(Arrays.asList("observe", "2"), trace);
        assertEquals(4, bear.getPower().getValue());
    }

    @Test
    public void failedPartDoesNotStartContinuation() {
        new Probe("multi", null) {
            @Override
            public boolean apply(Layer layer, SubLayer step, Ability source, Game game) {
                trace.add(step.name());
                effects.getLayeredEffectAbilities(this).clear();
                return false;
            }
        };
        effects.apply(currentGame);
        assertEquals(Collections.singletonList(CharacteristicDefining_7a.name()), trace);
    }

    @Test
    public void refreshPreservesTimestampRelativeToEffectStartingOnlyInSevenB() {
        new Probe("early", SetPT_7b);
        new Probe("later", SetPT_7b) {
            @Override
            public boolean hasLayer(Layer layer) {
                return layer == TypeChangingEffects_4 || layer == PTChangingEffects_7;
            }

            @Override
            public boolean apply(Layer layer, SubLayer step, Ability source, Game game) {
                return layer == TypeChangingEffects_4 || super.apply(layer, step, source, game);
            }
        };
        effects.apply(currentGame);
        assertEquals(Arrays.asList("early", "later"), trace);
    }
}
