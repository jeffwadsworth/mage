package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.PlayLandAbility;
import mage.abilities.SpellAbility;
import mage.abilities.costs.SacrificeCost;
import mage.abilities.effects.ContinuousEffect;
import mage.abilities.effects.Effect;
import mage.abilities.effects.common.continuous.BoostControlledEffect;
import mage.abilities.effects.common.continuous.BoostTargetEffect;
import mage.abilities.effects.common.continuous.GainAbilitySourceEffect;
import mage.abilities.effects.common.continuous.GainAbilityTargetEffect;
import mage.abilities.keyword.FlyingAbility;
import mage.abilities.keyword.IndestructibleAbility;
import mage.constants.Duration;
import mage.constants.PhaseStep;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.player.ai.MCTSPlayer.NextAction;
import mage.players.Player;

import java.util.Set;
import java.util.UUID;

/** Compare the actual cost and resolution of a priority play with keeping the position. */
final class MaterialReview {
    private final MCTSExecutor search;
    private final Game initial;
    private final UUID actor;
    private final long start;
    private final long allowance;
    private boolean settled;
    private int steps;
    private boolean advanceToAttack;

    MaterialReview(MCTSExecutor search, Game initial, UUID actor, long start, long allowance) {
        this.search = search;
        this.initial = initial;
        this.actor = actor;
        this.start = start;
        this.allowance = allowance;
    }

    private boolean expired() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - start >= allowance;
    }

    // Rollouts must not make attacking look bad by spending a removal
    // spell on their own unblocked creature. Use the same resolution check.
    boolean unsafeTarget(PriorityNextAction move) {
        if (move.isPass() || !initial.getStack().isEmpty() || move.ability().isModal()) {
            return false;
        }
        Set<UUID> targets = AiAnalysis.targets(move.ability());
        if (targets.size() != 1) {
            return false;
        }
        Permanent target = initial.getPermanent(targets.iterator().next());
        return target != null && actor.equals(target.getControllerId()) && reason(move, false) != null;
    }

    boolean hold(PriorityNextAction move) {
        String reason = reason(move, true);
        if (reason != null) {
            search.note(initial, move, reason);
            return true;
        }
        return false;
    }

    private String reason(PriorityNextAction move, boolean root) {
        ActivatedAbility ability = move.ability();
        if (move.isPass() || ability instanceof PlayLandAbility) {
            return null;
        }
        Set<UUID> targets = AiAnalysis.targets(ability);
        Permanent target = targets.size() == 1 ? initial.getPermanent(targets.iterator().next()) : null;
        boolean friendly = target != null && actor.equals(target.getControllerId());
        Effect effect = !ability.isModal() && ability.getEffects().size() == 1
                ? ability.getEffects().get(0) : null;
        boolean grant = effect instanceof GainAbilityTargetEffect || effect instanceof GainAbilitySourceEffect;
        boolean temporary = effect instanceof ContinuousEffect
                && ((ContinuousEffect) effect).getDuration() == Duration.EndOfTurn;
        if (target != null && !friendly && (effect instanceof BoostTargetEffect
                || effect instanceof GainAbilityTargetEffect) && effect.getOutcome().isGood()) {
            return "benefit to rival";
        }
        if (initial.getStack().size() != 0) {
            return null; // Responses may save a permanent or exploit an impending loss.
        }
        advanceToAttack = root && temporary && effect instanceof BoostControlledEffect && !inCombat(initial);
        if (advanceToAttack
                && (!actor.equals(initial.getActivePlayerId())
                || !initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS))) {
            return "no combat for temporary team boost";
        }
        boolean sacrifice = ability.getCosts().stream().anyMatch(SacrificeCost.class::isInstance);
        boolean spell = ability instanceof SpellAbility;
        if (!sacrifice && !friendly && !grant && (!spell || initial.getCard(ability.getSourceId()) == null
                || initial.getCard(ability.getSourceId()).isPermanent(initial))) {
            return null;
        }
        if (expired()) {
            return null;
        }
        search.countProbe();
        Game after = initial.createSimulationForAI();
        after.setGameOptions(initial.getOptions().copy());
        settled = false;
        steps = 0;
        if (!move.apply(after.getPlayer(actor), after)) {
            return null;
        }
        after.pause();
        after.resume();
        if (advanceToAttack && !settled && after.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN
                && !expired() && !after.checkIfGameIsOver()) {
            return "no attackers after team boost";
        }
        if (!settled || after.checkIfGameIsOver() || after.getTotalErrorsCount() != initial.getTotalErrorsCount()) {
            return null;
        }

        if (advanceToAttack && after.getOpponents(actor, true).size() == 1) {
            String plan = search.tryAttack(after, start, allowance);
            if (plan != null) {
                if (plan.isEmpty()) {
                    return "no profitable attack after team boost";
                }
                search.remember(move, plan);
            }
            return null;
        }
        UUID id = effect instanceof GainAbilitySourceEffect ? ability.getSourceId()
                : target == null ? null : target.getId();
        Permanent old = id == null ? null : initial.getPermanent(id);
        Permanent now = id == null ? null : after.getPermanent(id);
        if (grant && temporary && now != null && old != null) {
            if (now.hasAbility(FlyingAbility.getInstance(), after)
                    && !old.hasAbility(FlyingAbility.getInstance(), initial)
                    && !initial.getTurnStepType().isBefore(PhaseStep.DECLARE_BLOCKERS)) {
                return "evasion after blocks";
            }
            if (now.getAbilities().stream().map(Ability::getRule)
                    .allMatch(rule -> old.getAbilities().stream().anyMatch(a -> java.util.Objects.equals(a.getRule(), rule)))) {
                return "ability already present";
            }
            if (now.hasAbility(IndestructibleAbility.getInstance(), after)
                    && !old.hasAbility(IndestructibleAbility.getInstance(), initial)
                    && !inCombat(initial)) {
                return "no immediate threat for temporary protection";
            }
        }
        boolean selfDamage = friendly && now != null && now.getDamage() > target.getDamage();
        boolean lost = initial.getBattlefield().getAllActivePermanents(actor).stream()
                .anyMatch(p -> after.getPermanent(p.getId()) == null);
        double net = advantage(after) - advantage(initial);
        if (root && net > 0 && !lost && !selfDamage) {
            search.gain(move, net);
        }
        if (!lost && !selfDamage) {
            return null;
        }
        // Do not veto a combat trick by inspecting only the position before damage.
        if (sacrifice && inCombat(initial) && initial.getTurnStepType() != PhaseStep.COMBAT_DAMAGE
                && !selfDamage && relevantCombatSource(ability)) {
            return null;
        }
        if (selfDamage) {
            net -= 0.5 * (now.getDamage() - target.getDamage());
        }
        if (net <= 0) {
            return String.format(java.util.Locale.ROOT, "material loss %.2f", net);
        }
        return null;
    }

    private boolean relevantCombatSource(ActivatedAbility ability) {
        Permanent source = initial.getPermanent(ability.getSourceId());
        return source != null && (source.isAttacking() || source.getBlocking() > 0);
    }

    private static boolean inCombat(Game game) {
        PhaseStep step = game.getTurnStepType();
        return step == PhaseStep.DECLARE_ATTACKERS || step == PhaseStep.DECLARE_BLOCKERS
                || step == PhaseStep.FIRST_COMBAT_DAMAGE || step == PhaseStep.COMBAT_DAMAGE;
    }

    private double advantage(Game game) {
        return MCTSExecutor.position(game.getPlayer(actor), game)
                - game.getOpponents(actor, true).stream().map(game::getPlayer)
                .mapToDouble(p -> MCTSExecutor.position(p, game)).average().orElse(0);
    }

    boolean decide(Player player, Game game, NextAction decision) {
        if (advanceToAttack && decision == NextAction.SELECT_ATTACKERS && player.getId().equals(actor)
                && game.getTurnNum() == initial.getTurnNum()) {
            settled = true;
            game.pause();
            return false;
        }
        if (advanceToAttack && game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN) {
            game.pause();
            return false;
        }
        if (decision != NextAction.PRIORITY || expired() || ++steps > 32
                || game.getTurnNum() != initial.getTurnNum()) {
            game.pause();
            return false;
        }
        if (!advanceToAttack && game.getStack().isEmpty()) {
            settled = true;
            game.pause();
            return false;
        }
        player.pass(game);
        return false;
    }
}
