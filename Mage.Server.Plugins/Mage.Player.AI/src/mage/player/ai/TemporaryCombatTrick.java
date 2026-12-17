package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.ActivatedAbilityImpl;
import mage.abilities.SpellAbility;
import mage.abilities.effects.ContinuousEffect;
import mage.abilities.effects.Effect;
import mage.abilities.effects.common.continuous.BoostSourceEffect;
import mage.abilities.effects.common.continuous.BoostTargetEffect;
import mage.constants.Duration;
import mage.constants.PhaseStep;
import mage.constants.TimingRule;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.game.stack.StackObject;

import java.util.UUID;

/** Decide whether to hold a pure, temporary power/toughness trick at live priority. */
public final class TemporaryCombatTrick {
    private TemporaryCombatTrick() {
    }

    public static boolean hold(Game game, Ability play) {
        if (!(play instanceof ActivatedAbilityImpl) || play.isModal() || play.getEffects().size() != 1) {
            return false;
        }
        Effect effect = play.getEffects().get(0);
        if (!(effect instanceof BoostTargetEffect || effect instanceof BoostSourceEffect)
                || ((ContinuousEffect) effect).getDuration() != Duration.EndOfTurn) {
            return false;
        }
        UUID id = play.getSourceId();
        if (effect instanceof BoostTargetEffect) {
            if (play.getTargets().size() != 1 || play.getTargets().get(0).getTargets().size() != 1) {
                return false;
            }
            id = play.getFirstTarget();
        }
        Permanent creature = game.getPermanent(id);
        if (creature == null || !creature.isCreature(game)) {
            return false;
        }
        PhaseStep step = game.getTurnStepType();
        if ((step == PhaseStep.DECLARE_ATTACKERS || step == PhaseStep.DECLARE_BLOCKERS
                || step == PhaseStep.FIRST_COMBAT_DAMAGE)
                && (creature.isAttacking() || creature.getBlocking() > 0)) {
            return false;
        }
        // A sorcery may have to be played before attackers are declared.
        if (step.isBefore(PhaseStep.DECLARE_ATTACKERS)
                && (((ActivatedAbilityImpl) play).getTiming() != TimingRule.INSTANT
                || (play instanceof SpellAbility && game.getCard(play.getSourceId()) != null
                && !game.getCard(play.getSourceId()).isInstant(game)))) {
            return false;
        }
        for (StackObject pending : game.getStack()) {
            if (id.equals(pending.getSourceId()) || pending.getStackAbility().getAllSelectedTargets()
                    .stream().anyMatch(target -> target.getTargets().contains(creature.getId()))) {
                return false;
            }
        }

        // Use the engine's layers, marked damage, indestructibility and replacement
        // effects. Resolve only the proposed action, never the rest of the stack.
        Game probe = game.createSimulationForAI();
        probe.setGameOptions(game.getOptions().copy());
        probe.getState().resume();
        if (!probe.getPlayer(play.getControllerId()).activateAbility((ActivatedAbility) play.copy(), probe)) {
            return false;
        }
        probe.processAction();
        if (probe.getStack().size() != game.getStack().size() + 1
                || !play.getSourceId().equals(probe.getStack().getFirstOrNull().getSourceId())
                || !probe.getState().getTriggered(play.getControllerId()).isEmpty()) {
            return false;
        }
        probe.getStack().resolve(probe);
        probe.processAction();
        if (probe.checkStateAndTriggered() || probe.checkIfGameIsOver()) {
            return false;
        }
        return probe.getPermanent(id) != null;
    }
}
