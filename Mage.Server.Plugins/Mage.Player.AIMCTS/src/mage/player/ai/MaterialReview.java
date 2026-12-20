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
    private Permanent contested;
    private int replyIndex;
    private boolean answered;
    private boolean moreReplies;
    private int steps;
    private boolean advanceToAttack;
    private boolean waitForMain;
    private ResolutionChoices opponentChoices;

    private Game passed;
    private boolean checkedPass;
    private boolean throughDamage;
    private UUID payoffSource;
    private boolean payoffTriggered;
    private boolean waitingForExpiry;
    private Game combatPass;
    private final VariablePlays variable = new VariablePlays();
    private final java.util.List<Allocation> allocations = new java.util.ArrayList<>();

    // Keep the ordered target slots. A set loses the distinction between
    // assigning two roles to one recipient and splitting the roles.
    private static final class Allocation {
        final PriorityNextAction move;
        final int life;
        final int hand;
        final double margin;

        Allocation(PriorityNextAction move, Player player, double margin) {
            this.move = move;
            this.life = player.getLife();
            this.hand = player.getHand().size();
            this.margin = margin;
        }

        boolean improves(Allocation other) {
            ActivatedAbility a = move.ability();
            ActivatedAbility b = other.move.ability();
            return life > other.life && hand >= other.hand && margin > other.margin
                    && a.getSourceId().equals(b.getSourceId()) && a.getOriginalId().equals(b.getOriginalId())
                    && VariablePlays.order(move) == VariablePlays.order(other.move)
                    && java.util.Objects.equals(move.costChoice, other.move.costChoice)
                    && a.getModes().getSelectedModes().equals(b.getModes().getSelectedModes());
        }
    }

    void removeDominated(java.util.List<MCTSNodeNextAction> moves) {
        allocations.removeIf(sample -> !moves.contains(sample.move));
        Set<MCTSNodeNextAction> dominated = new java.util.HashSet<>();
        for (Allocation sample : allocations) {
            if (sample.life < initial.getPlayer(actor).getLife()
                    && allocations.stream().anyMatch(other -> other.improves(sample))) {
                dominated.add(sample.move);
            }
        }
        moves.removeIf(move -> {
            if (dominated.contains(move)) {
                search.note(initial, move, "same payment with better allocation");
                return true;
            }
            if (!variable.dominated(move)) {
                return false;
            }
            search.note(initial, move, "stronger payment preserves follow-ups");
            return true;
        });
    }

    static boolean noExpenditure(ActivatedAbility ability) {
        return !(ability instanceof SpellAbility || ability instanceof PlayLandAbility)
                && ability.getManaCosts().isEmpty() && ability.getManaCostsToPay().isEmpty()
                && ability.getCosts().stream().allMatch(cost ->
                    cost instanceof mage.abilities.costs.common.PayLoyaltyCost
                            && ((mage.abilities.costs.common.PayLoyaltyCost) cost).getAmount() >= 0);
    }
    private boolean checkedCombat;

    // Delay a voluntary commitment only when passing reaches a later window
    // with new information and the identical option is still legal there.
    boolean canWait(PriorityNextAction move) {
        if (!initial.getStack().isEmpty() || !actor.equals(initial.getActivePlayerId())
                || initial.getTurnStepType() != PhaseStep.UPKEEP || move.isPass()) {
            return false;
        }
        waitForMain = true;
        try {
            Game later = settle(null);
            if (later == null || !settled || expired() || later.getTotalErrorsCount() != initial.getTotalErrorsCount()
                    || later.getPlayer(actor).getHand().size() <= initial.getPlayer(actor).getHand().size()
                    || later.getPlayer(actor).getLife() < initial.getPlayer(actor).getLife()
                    || lostResource(initial, later)) {
                return false;
            }
            return PriorityNextAction.choices((MCTSPlayer) later.getPlayer(actor), later).stream()
                    .anyMatch(option -> option.key.equals(move.key));
        } finally {
            waitForMain = false;
        }
    }

    Game toAttackers(PriorityNextAction move) {
        advanceToAttack = true;
        throughDamage = false;
        Game game = settle(move);
        advanceToAttack = false;
        return settled && game != null && !expired() && game.getTotalErrorsCount() == initial.getTotalErrorsCount()
                ? game : null;
    }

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
        if (move.isPass() || move.ability() instanceof PlayLandAbility) {
            return false;
        }
        PlayImpact impact = new PlayImpact(move.ability(), initial, actor);
        if (impact.requiresProof()) {
            return reason(move, false) != null;
        }
        if (!initial.getStack().isEmpty() || move.ability().isModal()) {
            return false;
        }
        // A rollout can otherwise spend the newly deployed resource on
        // a losing follow-up that the live decision would have rejected.
        // Use the same material comparison regardless of who is targeted.
        if (move.spendsResources()) {
            return reason(move, false) != null;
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
        throughDamage = false;
        advanceToAttack = false;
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
        PlayImpact impact = new PlayImpact(ability, initial, actor);
        boolean verify = impact.needsCheck();
        boolean responding = !initial.getStack().isEmpty();
        boolean shield = temporary && (effect.getOutcome() == mage.constants.Outcome.Regenerate
                || effect.getOutcome() == mage.constants.Outcome.PreventDamage);
        boolean damagePending = initial.getTurnStepType() == PhaseStep.DECLARE_BLOCKERS
                || initial.getTurnStepType() == PhaseStep.FIRST_COMBAT_DAMAGE;
        if (shield && !responding && !damagePending) {
            return "no pending damage or destruction";
        }
        // An instant that creates only a damage reward can wait for blocks.
        // Test the trigger itself, including prevention and first strike.
        if (root && friendly && !grant && ability instanceof SpellAbility && effect != null
                && initial.getCard(ability.getSourceId()) != null && initial.getCard(ability.getSourceId()).isInstant(initial)) {
            Game resolved = settle(move);
            if (resolved != null && settled && resolved.getState().getDelayed().stream().anyMatch(d ->
                    ability.getSourceId().equals(d.getSourceId()) && d.getDuration() == Duration.EndOfTurn
                    && d.checkEventType(mage.game.events.GameEvent.getEvent(
                            mage.game.events.GameEvent.EventType.DAMAGED_PLAYER, actor, actor), resolved))) {
                if (!damagePending) {
                    return "wait for combat damage opportunity";
                }
                throughDamage = true;
                payoffSource = ability.getSourceId();
                payoffTriggered = false;
                try {
                    Game result = settle(move);
                    if (result == null || !payoffTriggered && !result.getPlayer(actor).hasWon()) {
                        return "no demonstrated damage payoff";
                    }
                    return null;
                } finally {
                    payoffSource = null;
                    throughDamage = false;
                }
            }
        }
        boolean reviewSetup = root && ability instanceof SpellAbility && targets.isEmpty();
        if (!verify && responding && !friendly && !move.spendsResources() && !reviewSetup && !(temporary && grant) && !shield) {
            return null;
        }
        // Resolve the existing stack first on a sibling copy. An unrelated
        // spell on the stack is not by itself a threat to the target.
        throughDamage = damagePending && (shield || temporary && grant || impact.temporaryPump);
        if (throughDamage && !checkedCombat) {
            checkedCombat = true;
            Game result = settle(null);
            if (result != null && (settled || result.checkIfGameIsOver())
                    && result.getTotalErrorsCount() == initial.getTotalErrorsCount()) {
                combatPass = result;
            }
        }
        if (responding && !throughDamage && !checkedPass) {
            checkedPass = true;
            advanceToAttack = false;
            Game result = settle(null);
            if (result != null && (settled || result.checkIfGameIsOver())
                    && result.getTotalErrorsCount() == initial.getTotalErrorsCount()) {
                passed = result;
            }
        }
        Game baseline = throughDamage ? combatPass : responding ? passed : initial;
        if (baseline == null) {
            return verify ? "no reliable pass comparison" : shield ? "unverified defensive effect" : null;
        }
        boolean preview = root && move.alternate() && ability instanceof SpellAbility
                && initial.getCard(ability.getSourceId()) != null && initial.getCard(ability.getSourceId()).isCreature(initial);
        advanceToAttack = root && temporary && effect instanceof BoostControlledEffect && !inCombat(initial);
        if (advanceToAttack
                && (!actor.equals(initial.getActivePlayerId())
                || !initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS))) {
            return "no combat for temporary team boost";
        }
        boolean sacrifice = ability.getCosts().stream().anyMatch(SacrificeCost.class::isInstance);
        boolean spell = ability instanceof SpellAbility;
        boolean free = root && !responding && targets.isEmpty() && noExpenditure(ability)
                && initial.getPermanent(ability.getSourceId()) != null
                && actor.equals(initial.getPermanent(ability.getSourceId()).getControllerId());
        // Verify development on a copy, including the actual payment and
        // entry triggers. Only an observed net gain can break a close tie.
        boolean deployment = root && !responding && spell && targets.isEmpty()
                && initial.getPlayer(actor).getHand().contains(ability.getSourceId())
                && initial.getCard(ability.getSourceId()) != null
                && initial.getCard(ability.getSourceId()).isPermanent(initial);
        boolean paidActivation = root && !spell && !free && !responding && temporary
                && !ability.getManaCostsToPay().isEmpty();
        boolean canChangePosition = root && !responding && !spell && actor.equals(initial.getActivePlayerId())
                && initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS);
        if (!canChangePosition && !move.spendsResources() && !paidActivation && !deployment && !verify && !free && !shield && !preview && !sacrifice && !friendly && !grant
                && (!spell || initial.getCard(ability.getSourceId()) == null
                || initial.getCard(ability.getSourceId()).isPermanent(initial))) {
            return null;
        }
        Game after = root ? compareAnswers(move) : settle(move);
        if (after == null) {
            if (impact.requiresProof()) {
                return "unverified tactical payoff";
            }
            if (shield) {
                return "defensive effect could not be verified";
            }
            return preview ? "alternative cost could not be verified" : null;
        }
        if (advanceToAttack && !settled && after.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN
                && !expired() && !after.checkIfGameIsOver()) {
            return "no attackers after team boost";
        }
        if (shield && !settled && !after.checkIfGameIsOver()) {
            return "defensive resolution incomplete";
        }
        if (after.checkIfGameIsOver()) {
            return after.getPlayer(actor).hasLost() && !baseline.getPlayer(actor).hasLost()
                    ? "losing resolution" : null;
        }
        if (!settled || after.getTotalErrorsCount() != initial.getTotalErrorsCount()) {
            if (impact.requiresProof()) {
                return "incomplete tactical comparison";
            }
            return null;
        }

        if (root) {
            search.checked(move);
        }
        if (root && spell && !responding) {
            ResolutionAudit audit = ((ComputerPlayer) after.getPlayer(actor)).resolutionAudit();
            if (audit != null && audit.wasted(initial, after, actor)) {
                return "no usable resolution";
            }
            if (ability.getTargets().size() > 1 && !ability.isModal()) {
                allocations.add(new Allocation(move, after.getPlayer(actor), advantage(after)));
            }
        }
        if (reviewSetup && !throughDamage && !advanceToAttack
                && ResolutionAudit.pending(after, ability.getSourceId()) && !hasContinuation(after, move)) {
            return "no demonstrated follow-up before expiry";
        }

        if (root && spell && !responding && target != null && !friendly
                && after.getPermanent(target.getId()) == null && !throughDamage
                && !advanceToAttack && answeredWithoutLoss(move, target)) {
            return "public reply preserves the target without a material trade";
        }

        if (verify) {
            boolean paidOff = impact.payoff(baseline, after, actor, ability.getSourceId());
            if (impact.rivalBenefit && (!paidOff || advantage(after) <= advantage(baseline))) {
                return "benefit to opponent without compensating gain";
            }
            if (!paidOff && impact.temporaryPump) {
                // Hold instant-speed pumps until blocks are known, except when
                // the play changes the attack or blocking options themselves.
                for (UUID id : impact.recipients) {
                    Permanent before = baseline.getPermanent(id);
                    Permanent boosted = after.getPermanent(id);
                    if (before == null || boosted == null || !actor.equals(boosted.getControllerId())) {
                        continue;
                    }
                    if (changesBlocks(baseline, after, before, boosted)
                            || actor.equals(initial.getActivePlayerId())
                            && initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS)
                            && initial.getOpponents(actor, true).stream().anyMatch(opponent ->
                            !before.canAttackInPrinciple(opponent, baseline) && boosted.canAttackInPrinciple(opponent, after))) {
                        paidOff = true;
                        break;
                    }
                }
                if (!paidOff) {
                    return throughDamage ? "same combat result as passing" : "wait for a useful combat window";
                }
            }
            if (impact.checkEffect && !paidOff) {
                return "no payoff over passing";
            }
            if (paidOff && throughDamage && impact.temporaryPump) {
                search.gain(move, 1);
                return null;
            }
        }

        Game attackState = after;
        if (preview) {
            UUID source = ability.getSourceId();
            if (after.getPermanent(source) == null || after.getState().getDelayed().stream()
                    .noneMatch(d -> source.equals(d.getSourceId()) && d.getEffects().stream()
                            .anyMatch(mage.abilities.effects.common.ReturnToHandTargetEffect.class::isInstance))) {
                return null;
            }
            // A temporary body can also pay for itself on entry.
            if (after.getPlayer(actor).getHand().size() >= initial.getPlayer(actor).getHand().size()
                    || initial.getOpponents(actor, true).stream().anyMatch(id ->
                    after.getPlayer(id).getLife() < initial.getPlayer(id).getLife()
                    || after.getBattlefield().getAllActivePermanents(id).size()
                    < initial.getBattlefield().getAllActivePermanents(id).size())) {
                return null;
            }
            if (!actor.equals(initial.getActivePlayerId())) {
                return null;
            }
            if (!initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS)) {
                return "temporary attacker after combat";
            }
            advanceToAttack = true;
            attackState = settle(move);
            if (attackState == null || !settled || attackState.getOpponents(actor, true).size() != 1) {
                return "temporary attack unverified";
            }
        }
        if (advanceToAttack && after.getOpponents(actor, true).size() == 1) {
            String plan = search.tryAttack(attackState, start, allowance, preview ? ability.getSourceId() : null);
            if (preview && (plan == null || plan.isEmpty())) {
                return "no verified attack with temporary creature";
            }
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
        if (shield) {
            if (savedMaterial(baseline, after)) {
                search.gain(move, 3);
                return null;
            }
            return "no damage or loss prevented";
        }
        Permanent old = id == null ? null : baseline.getPermanent(id);
        Permanent now = id == null ? null : after.getPermanent(id);
        if (temporary && grant && id != null && (responding || throughDamage)) {
            Permanent original = initial.getPermanent(id);
            // A creature that blinked has changed zones even if its UUID survived.
            boolean kept = original != null && now != null && actor.equals(now.getControllerId())
                    && initial.getState().getZoneChangeCounter(id) == after.getState().getZoneChangeCounter(id);
            if (!kept && original != null && actor.equals(original.getControllerId())) {
                return "temporary grant did not preserve target";
            }
            if (kept && (old == null || !actor.equals(old.getControllerId())
                    || baseline.getState().getZoneChangeCounter(id) != initial.getState().getZoneChangeCounter(id))) {
                search.gain(move, 3);
                return null;
            }
            if (kept && now.hasAbility(IndestructibleAbility.getInstance(), after)
                    && !original.hasAbility(IndestructibleAbility.getInstance(), initial)) {
                return "indestructibility prevented no loss";
            }
        }
        if (responding && (old == null || now == null || !old.getControllerId().equals(now.getControllerId())
                || old.getDamage() != now.getDamage())) {
            // Passing loses or changes the target. Keep the potential save.
            if (old == null && now != null && friendly) {
                search.gain(move, 3);
            }
            return null;
        }
        if (grant && temporary && now != null && old != null) {
            if (now.hasAbility(FlyingAbility.getInstance(), after)
                    && !old.hasAbility(FlyingAbility.getInstance(), baseline)) {
                if (!changesBlocks(baseline, after, old, now)) {
                    return "no change to legal blocks";
                }
                if (root && !responding && actor.equals(initial.getActivePlayerId())
                        && initial.getTurnStepType().isBefore(PhaseStep.DECLARE_ATTACKERS)
                        && after.getOpponents(actor, true).size() == 1) {
                    advanceToAttack = true;
                    Game combat = settle(move);
                    if (combat != null && settled) {
                        String attack = search.tryAttack(combat, start, allowance, id);
                        if (attack != null && !attack.isEmpty()) {
                            search.remember(move, attack);
                        }
                    }
                }
            }
            if (now.getAbilities().stream().map(Ability::getRule)
                    .allMatch(rule -> old.getAbilities().stream().anyMatch(a -> java.util.Objects.equals(a.getRule(), rule)))) {
                return "ability already present";
            }
            if (now.hasAbility(IndestructibleAbility.getInstance(), after)
                    && !old.hasAbility(IndestructibleAbility.getInstance(), baseline)
                    && !damagePending) {
                return "no immediate threat for temporary protection";
            }
        }
        if (responding) {
            // The stack may already remove the resource. Compare with the
            // settled pass branch, not the board before the pending action.
            if (!throughDamage && !baseline.checkIfGameIsOver()
                    && lostResource(baseline, after) && advantage(after) <= advantage(baseline)) {
                return "additional loss versus resolving the pending stack";
            }
            return null;
        }
        boolean selfDamage = friendly && now != null && now.getDamage() > target.getDamage();
        boolean lost = lostResource(initial, after);
        double net = advantage(after) - advantage(initial);
        // A resource can leave and return under the same identifier. A
        // new incarnation with no improvement is not a free payment.
        if (sacrifice && !lost && !throughDamage && !inCombat(initial) && net <= 0
                && unchangedReplacement(initial, after, actor)) {
            return "replacement without demonstrated gain";
        }
        if (root && !lost && !selfDamage && spell && !throughDamage && !advanceToAttack
                && initial.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN && actor.equals(initial.getActivePlayerId())
                && net >= 0 && after.getPlayer(actor).getLife() >= initial.getPlayer(actor).getLife()) {
            Player before = initial.getPlayer(actor);
            Player next = after.getPlayer(actor);
            ResolutionAudit audit = ((ComputerPlayer) next).resolutionAudit();
            if (audit != null && audit.selected != null && next.getHand().contains(audit.selected)
                    && !before.getHand().contains(audit.selected) && before.getHand().contains(ability.getSourceId())
                    && !next.getHand().contains(ability.getSourceId()) && next.getHand().size() >= before.getHand().size()) {
                search.selection(move);
            }
        }
        if (root && settled && !responding && net > 0) {
            search.considerFinish(move, after);
        }
        if (paidActivation && settled && net <= 0 && !visibleChange(initial, after, ability.getSourceId())) {
            // An invisible, expiring change needs evidence beyond a noisy
            // rollout. Preserve changes to actual available declarations.
            boolean changed = initial.getBattlefield().getAllActivePermanents(actor).stream()
                    .anyMatch(p -> after.getPermanent(p.getId()) != null
                            && changesBlocks(initial, after, p, after.getPermanent(p.getId())));
            if (!changed) {
                search.requireEvidence(move);
            }
        }
        if (root && spell && !ability.isModal() && !lost && !selfDamage && net <= 0
                && targets.isEmpty() && !visibleChange(initial, after, ability.getSourceId())) {
            // Some engine effects return success even when the affected set
            // is empty. Require paired evidence for a less visible payoff.
            search.requireEvidence(move);
        }
        if (root && !lost && !selfDamage && !responding) {
            Permanent prior = initial.getPermanent(ability.getSourceId());
            Permanent result = after.getPermanent(ability.getSourceId());
            boolean grew = free && settled && !ability.getCosts().isEmpty() && prior != null && result != null
                    && actor.equals(result.getControllerId())
                    && result.getCounters(after).getTotalCount() > prior.getCounters(initial).getTotalCount();
            if (free && net >= 0 && after.getPlayer(actor).getLife() >= initial.getPlayer(actor).getLife()
                    && after.getPlayer(actor).getHand().size() >= initial.getPlayer(actor).getHand().size()
                    && (grew || net > 0 && after.getBattlefield().getAllActivePermanents(actor).size()
                    > initial.getBattlefield().getAllActivePermanents(actor).size())) {
                search.verifiedGain(move);
            }
            if (!expired() && !ability.getManaCostsToPay().getVariableCosts().isEmpty()
                    && (friendly && now != null || target == null)) {
                variable.observe(move, initial, after, now, actor);
            }
        }
        if (root && net > 0 && !lost && !selfDamage) {
            if (!deployment || preview) {
                search.gain(move, net);
            } else {
                Permanent entered = after.getPermanent(ability.getSourceId());
                if (entered != null && actor.equals(entered.getControllerId())
                        && after.getPlayer(actor).getLife() >= initial.getPlayer(actor).getLife()
                        && after.getPlayer(actor).getHand().size() >= initial.getPlayer(actor).getHand().size() - 1) {
                    search.recordDeployment(move);
                }
            }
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

    // Re-run the same cast, allowing one legal, publicly visible reply.
    // A speculative card in a sampled hand must never veto a real play.
    private boolean answeredWithoutLoss(PriorityNextAction move, Permanent target) {
        boolean completed = settled;
        contested = target;
        try {
            for (replyIndex = 0; replyIndex < 4 && !expired(); replyIndex++) {
                answered = moreReplies = false;
                Game result = settle(move);
                if (answered && result != null && settled && !result.checkIfGameIsOver()
                        && result.getTotalErrorsCount() == initial.getTotalErrorsCount()) {
                    Permanent kept = result.getPermanent(target.getId());
                    if (kept != null && target.getControllerId().equals(kept.getControllerId())
                            && initial.getState().getZoneChangeCounter(target.getId())
                            == result.getState().getZoneChangeCounter(target.getId())
                            && advantage(result) < advantage(initial)
                            && !savedMaterial(initial, result)
                            && MCTSExecutor.position(result.getPlayer(target.getControllerId()), result)
                            >= MCTSExecutor.position(initial.getPlayer(target.getControllerId()), initial)) {
                        return true;
                    }
                }
                if (!moreReplies) {
                    break;
                }
            }
            return false;
        } finally {
            contested = null;
            settled = completed;
        }
    }

    private boolean tryReply(MCTSPlayer player, Game game) {
        int index = 0;
        PriorityNextAction selected = null;
        for (MCTSNodeNextAction action : PriorityNextAction.choices(player, game)) {
            PriorityNextAction reply = (PriorityNextAction) action;
            ActivatedAbility ability = reply.ability();
            if (reply.isPass() || ability instanceof SpellAbility || initial.getPermanent(ability.getSourceId()) == null
                    || !(contested.getId().equals(ability.getSourceId())
                    || AiAnalysis.targets(ability).contains(contested.getId()))) {
                continue;
            }
            if (index++ == replyIndex) {
                selected = reply;
            } else if (selected != null) {
                moreReplies = true;
                break;
            }
        }
        return selected != null && selected.apply(player, game);
    }

    private boolean savedMaterial(Game before, Game after) {
        if (after.getPlayer(actor).getLife() > before.getPlayer(actor).getLife()) {
            return true;
        }
        for (Permanent p : initial.getBattlefield().getAllActivePermanents(actor)) {
            Permanent old = before.getPermanent(p.getId());
            Permanent now = after.getPermanent(p.getId());
            if (now != null && actor.equals(now.getControllerId())
                    && initial.getState().getZoneChangeCounter(p.getId()) == after.getState().getZoneChangeCounter(p.getId())
                    && (old == null || old.getDamage() > now.getDamage())) {
                return true;
            }
        }
        return false;
    }

    private boolean changesBlocks(Game before, Game after, Permanent old, Permanent now) {
        if (!initial.getTurnStepType().isBefore(PhaseStep.DECLARE_BLOCKERS)) {
            return false;
        }
        boolean attacking = actor.equals(initial.getActivePlayerId());
        for (UUID rival : initial.getOpponents(actor, true)) {
            for (Permanent other : before.getBattlefield().getAllActivePermanents(rival)) {
                Permanent next = after.getPermanent(other.getId());
                if (next == null || !other.isCreature(before)) {
                    continue;
                }
                if (attacking && other.canBlock(old.getId(), before) && !next.canBlock(now.getId(), after)) {
                    return true;
                }
                if (!attacking && before.getCombat().getAttackers().contains(other.getId())
                        && !old.canBlock(other.getId(), before) && now.canBlock(next.getId(), after)) {
                    return true;
                }
            }
        }
        return false;
    }

    // Replay from the priority window, never from a partially resolved stack.
    // The selected transcript also accompanies the move in deeper rollouts.
    Game compareAnswers(PriorityNextAction move) {
        UUID source = move.isPass() ? initial.getStack().peek().getSourceId() : move.ability().getSourceId();
        java.util.List<java.util.List<String>> branches = new java.util.ArrayList<>();
        branches.add(java.util.Collections.emptyList());
        Game best = null;
        double score = Double.NEGATIVE_INFINITY;
        boolean complete = false;
        for (int i = 0; i < branches.size() && i < 8 && !expired(); i++) {
            ResolutionChoices trial = new ResolutionChoices(source, initial.getTurnNum(), branches.get(i), branches);
            Game result = compareResponses(move, trial);
            if (result == null || (!settled && !result.checkIfGameIsOver())
                    || result.getTotalErrorsCount() != initial.getTotalErrorsCount()) {
                continue;
            }
            if (i == 0 && !trial.hasAnswers()) {
                return result;
            }
            double value = search.evaluate(result);
            if (value > score) {
                best = result;
                complete = settled;
                score = value;
                move.resolution = trial.hasAnswers() ? trial.replay() : null;
            }
        }
        settled = complete;
        if (move.resolution != null) {
            search.note(initial, move, "compared resolution choices");
        }
        return best;
    }

    // Do not pay an irreversible cost on the assumption that an opponent
    // will accept an optional action. Keep the worse of two legal replies.
    private Game compareResponses(PriorityNextAction move, ResolutionChoices trial) {
        if (move.isPass() || !move.spendsResources()) {
            return settle(move.isPass() ? null : move, trial);
        }
        try {
            opponentChoices = ResolutionChoices.opponent(false);
            Game normal = settle(move, trial);
            if (normal == null || !opponentChoices.offered || expired()
                    || !settled && !normal.checkIfGameIsOver()) {
                return normal;
            }
            boolean complete = settled;
            opponentChoices = ResolutionChoices.opponent(true);
            Game declined = settle(move, trial.replay());
            if (declined != null && (settled || declined.checkIfGameIsOver())
                    && declined.getTotalErrorsCount() == initial.getTotalErrorsCount()
                    && search.evaluate(declined) < search.evaluate(normal)) {
                return declined;
            }
            settled = complete;
            return normal;
        } finally {
            opponentChoices = null;
        }
    }

    private Game settle(PriorityNextAction move) {
        return settle(move, null);
    }

    // Ask the engine to execute the next legal choices after paying the
    // setup cost. Merely having something in hand is insufficient.
    private boolean hasContinuation(Game after, PriorityNextAction setup) {
        payoffSource = setup.ability().getSourceId();
        boolean originalSettled = settled;
        try {
            // Some pending work needs no further action. Give it a chance to
            // fire naturally before testing voluntary continuations.
            waitingForExpiry = true;
            payoffTriggered = false;
            Game idle = settle(after, null, null);
            waitingForExpiry = false;
            if (payoffTriggered || idle != null && idle.getPlayer(actor).hasWon()) {
                return true;
            }
            boolean triggered = false;
            for (MCTSNodeNextAction candidate : PriorityNextAction.choices((MCTSPlayer) after.getPlayer(actor), after)) {
                if (expired()) {
                    break;
                }
                if (!candidate.isPass()) {
                    payoffTriggered = false;
                    Game result = settle(after, (PriorityNextAction) candidate, null);
                    if (result != null && result.getTotalErrorsCount() == initial.getTotalErrorsCount()) {
                        if (result.getPlayer(actor).hasWon()) {
                            search.winningSetup = setup;
                            return true;
                        }
                        triggered |= payoffTriggered;
                    }
                }
            }
            return triggered;
        } finally {
            payoffSource = null;
            waitingForExpiry = false;
            settled = originalSettled;
        }
    }

    private Game settle(PriorityNextAction move, ResolutionChoices trial) {
        return settle(initial, move, trial);
    }

    private Game settle(Game base, PriorityNextAction move, ResolutionChoices trial) {
        if (expired()) {
            return null;
        }
        search.countProbe();
        Game after = base.createSimulationForAI();
        after.setGameOptions(base.getOptions().copy());
        if (move != null && move.ability() instanceof SpellAbility) {
            ((ComputerPlayer) after.getPlayer(actor)).observeResolution(move.ability().getSourceId());
        }
        settled = false;
        steps = 0;
        if (trial != null) {
            ((MCTSPlayer) after.getPlayer(actor)).resolution = trial;
            if (opponentChoices != null) {
                for (UUID rival : after.getOpponents(actor, true)) {
                    ((MCTSPlayer) after.getPlayer(rival)).resolution = opponentChoices;
                }
            }
        }
        if (move != null && !move.apply(after.getPlayer(actor), after, trial == null)) {
            return null;
        }
        after.pause();
        after.resume();
        return after;
    }

    private boolean visibleChange(Game base, Game after, UUID source) {
        if (base.getState().getDelayed().size() != after.getState().getDelayed().size()) {
            return true;
        }
        for (Player before : base.getPlayers().values()) {
            UUID id = before.getId();
            Player next = after.getPlayer(id);
            if (next == null || next.getLife() != before.getLife()
                    || before.getLibrary().size() != next.getLibrary().size()
                    || before.getHand().size() - (before.getHand().contains(source) ? 1 : 0) != next.getHand().size()
                    || before.getGraveyard().size() != next.getGraveyard().size()
                            - (next.getGraveyard().contains(source) ? 1 : 0)) {
                return true;
            }
            java.util.Collection<Permanent> board = base.getBattlefield().getAllActivePermanents(id);
            if (board.size() != after.getBattlefield().getAllActivePermanents(id).size()) {
                return true;
            }
            for (Permanent old : board) {
                Permanent now = after.getPermanent(old.getId());
                if (now == null || !now.getControllerId().equals(id)
                        || old.getPower().getValue() != now.getPower().getValue()
                        || old.getToughness().getValue() != now.getToughness().getValue()
                        || old.getDamage() != now.getDamage() || old.getAbilities().size() != now.getAbilities().size()
                        || old.isTapped() != now.isTapped() && (!actor.equals(id) || !old.isLand(base))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean unchangedReplacement(Game before, Game after, UUID actor) {
        for (Permanent old : before.getBattlefield().getAllActivePermanents(actor)) {
            UUID id = old.getId();
            Permanent next = after.getPermanent(id);
            if (next != null && before.getState().getZoneChangeCounter(id) != after.getState().getZoneChangeCounter(id)
                    && old.getCounters(before).getTotalCount() == next.getCounters(after).getTotalCount()
                    && old.getPower().getValue() == next.getPower().getValue()
                    && old.getToughness().getValue() == next.getToughness().getValue()
                    && old.getDamage() <= next.getDamage() && (!old.isTapped() || next.isTapped())) {
                return true;
            }
        }
        return false;
    }

    private boolean lostResource(Game before, Game after) {
        return before.getBattlefield().getAllActivePermanents(actor).stream()
                .anyMatch(p -> after.getPermanent(p.getId()) == null
                        || !actor.equals(after.getPermanent(p.getId()).getControllerId()));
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
        if (waitingForExpiry && decision != NextAction.PRIORITY && !expired()
                && game.getTurnNum() == initial.getTurnNum() && ++steps <= 32) {
            return false;
        }
        if (decision != NextAction.PRIORITY || expired() || ++steps > 32
                || game.getTurnNum() != initial.getTurnNum()) {
            game.pause();
            return false;
        }
        if (contested != null && !answered && !game.getStack().isEmpty()
                && contested.getControllerId().equals(player.getId())) {
            answered = tryReply((MCTSPlayer) player, game);
            if (answered) {
                return true;
            }
        }
        if (payoffSource != null && ResolutionAudit.triggered(game, payoffSource)) {
            payoffTriggered = true;
        }
        if ((waitingForExpiry && !payoffTriggered)
                || (throughDamage && game.getTurnStepType().isBefore(PhaseStep.END_COMBAT))) {
            player.pass(game);
            return false;
        }
        if (waitForMain && (game.getTurnStepType() != PhaseStep.PRECOMBAT_MAIN
                || !actor.equals(player.getId()))) {
            player.pass(game);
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
