package mage.abilities.effects;

import mage.abilities.MageSingleton;
import mage.abilities.common.SimpleStaticAbility;
import mage.abilities.keyword.FlyingAbility;
import org.apache.log4j.Logger;
import org.apache.log4j.SimpleLayout;
import org.apache.log4j.WriterAppender;
import org.junit.Test;

import java.io.StringWriter;
import java.util.UUID;

import static org.junit.Assert.*;

public class ContinuousEffectsSourceTest {

    // Model a freshly deserialized singleton without resetting global keyword state.
    private static final class SharedAbility extends SimpleStaticAbility implements MageSingleton {
        SharedAbility(RestrictionEffect effect) {
            super(effect);
        }

        @Override
        public SharedAbility copy() {
            return this;
        }
    }

    private static RestrictionEffect restriction() {
        return (RestrictionEffect) FlyingAbility.getInstance().getEffects().get(0).copy();
    }

    @Test
    public void sharedEffectCanBeRegisteredAgainInSimulationCopy() {
        RestrictionEffect effect = restriction();
        SharedAbility shared = new SharedAbility(effect);
        ContinuousEffects original = new ContinuousEffects();
        original.addEffect(effect, shared);
        ContinuousEffects simulation = original.copy();
        simulation.addEffect(effect.copy(), shared);
        assertEquals(1, simulation.getRestrictionEffects().size());
        assertNull(shared.getSourceId());
    }

    @Test
    public void controllerUpdatesIgnoreSharedAbilitiesButValidateOrdinarySources() {
        RestrictionEffect effect = restriction();
        SharedAbility shared = new SharedAbility(effect);
        ContinuousEffects effects = new ContinuousEffects();
        effects.addEffect(effect, shared);
        UUID source = UUID.randomUUID();
        UUID controller = UUID.randomUUID();
        Logger logger = Logger.getLogger(ContinuousEffects.class);
        StringWriter log = new StringWriter();
        WriterAppender capture = new WriterAppender(new SimpleLayout(), log);
        logger.addAppender(capture);
        try {
            effects.copy().setController(source, controller);
            assertNull(shared.getControllerId());
            assertFalse(log.toString(), log.toString().contains("no sourceId"));

            SimpleStaticAbility ordinary = new SimpleStaticAbility(effect);
            effects.addEffect(effect, ordinary);
            effects.setController(source, controller);
            assertTrue(log.toString(), log.toString().contains("no sourceId"));
            ordinary.setSourceId(source);
            effects.setController(UUID.randomUUID(), controller);
            assertNull(ordinary.getControllerId());
            effects.setController(source, controller);
            assertEquals(controller, ordinary.getControllerId());
        } finally {
            logger.removeAppender(capture);
            capture.close();
        }
    }
}
