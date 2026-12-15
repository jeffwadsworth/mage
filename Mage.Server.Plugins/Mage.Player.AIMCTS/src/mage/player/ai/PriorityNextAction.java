package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.PlayLandAbility;
import mage.abilities.common.PassAbility;
import mage.abilities.costs.VariableCost;
import mage.abilities.costs.common.DiscardHandCost;
import mage.abilities.costs.common.DiscardTargetCost;
import mage.abilities.costs.common.DiscardXTargetCost;
import mage.abilities.costs.common.PayLifeCost;
import mage.abilities.costs.common.PayVariableLifeCost;
import mage.abilities.costs.SacrificeCost;
import mage.abilities.costs.common.SacrificeXTargetCost;
import mage.abilities.effects.common.ReturnToHandTargetEffect;
import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.players.Player;
import mage.target.Target;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

final class PriorityNextAction extends MCTSNodeNextAction {
    private static final String PAYMENT = "mctsPayment";
    private final ActivatedAbility ability;
    String plannedAttack;

    static Integer payment(Ability source) {
        return source == null || source.getCostsTagMap() == null ? null
                : (Integer) source.getCostsTagMap().get(PAYMENT);
    }

    ActivatedAbility ability() {
        return ability;
    }

    boolean shouldHold(Game game) {
        return TemporaryCombatTrick.hold(game, ability);
    }

    boolean usesRivalPermanent(UUID actor, Game game) {
        Permanent source = ability.getSourceId() == null ? null : game.getPermanent(ability.getSourceId());
        return source != null && !actor.equals(source.getControllerId()) && !ability.getManaCosts().isEmpty();
    }

    boolean spendsResources() {
        return ability.getCosts().stream().anyMatch(c -> c instanceof PayLifeCost
                || c instanceof DiscardTargetCost || c instanceof DiscardHandCost
                || c instanceof SacrificeCost) || payment(ability) != null;
    }

    // Let the first payment resolve before buying the same effect again.
    private boolean pending(Player player, Game game) {
        if (!spendsResources()) {
            return false;
        }
        if (game.getStack().stream().anyMatch(s -> player.getId().equals(s.getControllerId())
                && ability.getSourceId().equals(s.getSourceId())
                && ability.getOriginalId().equals(s.getStackAbility().getOriginalId()))) {
            return true;
        }
        // Cards scheduled for delivery still consume future hand space.
        long due = game.getState().getDelayed().stream()
                .filter(d -> player.getId().equals(d.getControllerId())
                        && ability.getSourceId().equals(d.getSourceId())
                        && d.getEffects().stream().anyMatch(ReturnToHandTargetEffect.class::isInstance))
                .count();
        return due > 0 && (player.getHand().size() + due >= player.getMaxHandSize()
                || !player.getLibrary().hasCards());
    }

    static void addPayments(Ability ability, Game game, List<Ability> options) {
        for (VariableCost cost : ability.getCosts().getVariableCosts()) {
            if (!(cost instanceof PayVariableLifeCost || cost instanceof DiscardXTargetCost
                    || cost instanceof SacrificeXTargetCost)) {
                continue;
            }
            int min = cost.getMinValue(ability, game);
            int max = cost.getMaxValue(ability, game);
            Player player = game.getPlayer(ability.getControllerId());
            if (cost instanceof PayVariableLifeCost) {
                max = Math.min(max, player.getLife() - 1);
            } else if (cost instanceof DiscardXTargetCost && player.getHand().contains(ability.getSourceId())) {
                max = Math.min(max, player.getHand().size() - 1);
            }
            // Bound branching even with an arbitrarily large life total.
            for (int x : new LinkedHashSet<>(Arrays.asList(min, 1, 2, 3, max / 2, max))) {
                if (x >= min && x <= max) {
                    Ability copy = ability.copy();
                    copy.setCostsTag(PAYMENT, x);
                    copy.setCostsTag("X", x);
                    copy.adjustTargets(game);
                    options.add(copy);
                }
            }
            return;
        }
        options.add(ability);
    }

    PriorityNextAction(UUID actor, ActivatedAbility ability) {
        super(actor, describe(ability));
        this.ability = ability;
    }

    private static String describe(ActivatedAbility ability) {
        if (ability instanceof PassAbility) {
            return "pass";
        }
        StringBuilder key = new StringBuilder("activate/").append(ability.getSourceId())
                .append('/').append(ability.getOriginalId()).append('/').append(ability.getManaCostsToPay().getText());
        ability.getManaCostsToPay().getVariableCosts().forEach(cost -> key.append("/X=").append(cost.getAmount()));
        if (payment(ability) != null) {
            key.append("/payment=").append(payment(ability));
        }
        for (UUID id : ability.getModes().getSelectedModes()) {
            key.append('/').append(id);
            appendTargets(key, ability.getModes().get(id).getTargets());
        }
        appendTargets(key, ability.getCosts().getTargets());
        return key.toString();
    }

    private static void appendTargets(StringBuilder key, Iterable<Target> targets) {
        for (Target target : targets) {
            key.append('/');
            for (UUID id : target.getTargets()) {
                key.append(id).append(':').append(target.getTargetAmount(id)).append(',');
            }
        }
    }

    static List<MCTSNodeNextAction> choices(MCTSPlayer player, Game game) {
        List<MCTSNodeNextAction> actions = new ArrayList<>();
        for (Ability option : player.getPlayableOptions(game)) {
            PriorityNextAction action = new PriorityNextAction(player.getId(), (ActivatedAbility) option);
            if (!action.pending(player, game)) {
                actions.add(action);
            }
        }
        actions.sort((a, b) -> Boolean.compare(((PriorityNextAction) b).ability instanceof PlayLandAbility,
                ((PriorityNextAction) a).ability instanceof PlayLandAbility));
        return actions;
    }

    @Override
    boolean isPass() {
        return ability instanceof PassAbility;
    }

    @Override
    String describe(Game game) {
        return AiAnalysis.describe(game, ability) + (payment(ability) == null ? "" : " X=" + payment(ability));
    }

    @Override
    boolean apply(Player player, Game game) {
        return player.activateAbility((ActivatedAbility) ability.copy(), game);
    }
}
