package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.SpellAbility;
import mage.abilities.costs.AlternativeSourceCosts;
import mage.choices.Choice;
import mage.util.CardUtil;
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
    ResolutionChoices resolution;
    final String costChoice;
    private static final ThreadLocal<PriorityNextAction> CAST = new ThreadLocal<>();

    // AbilityImpl offers a keyed menu during activation. Bind the same option
    // to simulations and execution, even when the order of the menu changes.
    static Boolean chooseCost(Choice choice, UUID player) {
        PriorityNextAction move = CAST.get();
        if (move == null || move.costChoice == null || !player.equals(move.ability.getControllerId())
                || !choice.isKeyChoice() || !("You may choose an alternative cost".equals(choice.getMessage())
                || "Choose an alternative cost".equals(choice.getMessage()))) {
            return null;
        }
        for (java.util.Map.Entry<String, String> item : choice.getKeyChoices().entrySet()) {
            if (move.costChoice.isEmpty() ? item.getValue().startsWith("Cast with no alternative cost:")
                    : move.costChoice.equals(item.getValue())) {
                choice.setChoiceByKey(item.getKey());
                return true;
            }
        }
        return false;
    }

    // The engine pays mana before the non-mana costs. Do not spend a
    // permanent's tap twice when that same source must pay a tap cost.
    static <T extends mage.MageObject> List<T> reserveTap(List<T> sources, UUID player) {
        PriorityNextAction move = CAST.get();
        if (move != null && player.equals(move.ability.getControllerId()) && move.ability.hasTapCost()) {
            sources.removeIf(source -> source.getId().equals(move.ability.getSourceId())
                    && source.getAbilities().getActivatedManaAbilities(mage.constants.Zone.BATTLEFIELD)
                    .stream().allMatch(Ability::hasTapCost));
        }
        return sources;
    }

    static boolean activating() {
        return CAST.get() != null;
    }

    boolean alternate() {
        return costChoice != null && !costChoice.isEmpty();
    }

    static Integer payment(Ability source) {
        return source == null || source.getCostsTagMap() == null ? null
                : (Integer) source.getCostsTagMap().get(PAYMENT);
    }

    ActivatedAbility ability() {
        return ability;
    }

    // A single assignment to the current state is usually wasted. A pending
    // response or a second effect can give a repeat activation real value.
    static boolean redundantActivation(ActivatedAbility ability, Game game) {
        if (!game.getStack().isEmpty() || ability.isModal() || ability.getEffects().size() != 1
                || ability instanceof SpellAbility || !ability.getCosts().isEmpty()) {
            return false;
        }
        mage.abilities.effects.Effect effect = ability.getEffects().get(0);
        boolean attach = effect.getClass() == mage.abilities.effects.common.AttachEffect.class;
        boolean tap = effect.getClass() == mage.abilities.effects.common.TapTargetEffect.class;
        boolean untap = effect.getClass() == mage.abilities.effects.common.UntapTargetEffect.class;
        if (!attach && !tap && !untap) {
            return false;
        }
        java.util.Set<UUID> targets = AiAnalysis.targets(ability);
        if (targets.size() != 1) {
            return false;
        }
        Permanent target = game.getPermanent(targets.iterator().next());
        Permanent source = game.getPermanent(ability.getSourceId());
        if (source == null || target == null) {
            return false;
        }
        if (attach) {
            return source.isAttachedTo(target.getId());
        }
        // Mana payment may itself tap a mana source before the effect resolves.
        return tap ? target.isTapped() : !target.isTapped() && ability.getManaCosts().isEmpty();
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
        this(actor, ability, null);
    }

    PriorityNextAction(UUID actor, ActivatedAbility ability, String costChoice) {
        this(actor, ability, costChoice, null);
    }

    PriorityNextAction(UUID actor, ActivatedAbility ability, String costChoice, ResolutionChoices entry) {
        super(actor, describe(ability) + (costChoice == null ? "" : "/cost=" + costChoice)
                + (entry == null ? "" : "/entry=" + entry.describe()));
        this.resolution = entry;
        this.costChoice = costChoice;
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
            if (!action.pending(player, game) && !redundantActivation(action.ability, game)) {
                if (option instanceof SpellAbility && game.getCard(option.getSourceId()) != null) {
                    List<AlternativeSourceCosts> costs = new ArrayList<>(player.getAlternativeSourceCosts());
                    for (Ability a : CardUtil.getAbilities(game.getCard(option.getSourceId()), game)) {
                        if (a instanceof AlternativeSourceCosts) {
                            costs.add((AlternativeSourceCosts) a);
                        }
                    }
                    java.util.Set<String> available = new LinkedHashSet<>();
                    for (AlternativeSourceCosts cost : costs) {
                        if (cost.isAvailable(option, game) && cost.canActivateAlternativeCostsNow(option, game)) {
                            available.add(cost.getAlternativeCostText(option, game));
                        }
                    }
                    if (!available.isEmpty()) {
                        actions.add(new PriorityNextAction(player.getId(), action.ability, ""));
                        for (String cost : available) {
                            actions.add(new PriorityNextAction(player.getId(), action.ability, cost));
                        }
                        continue;
                    }
                }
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
        StringBuilder modes = new StringBuilder();
        if (ability.isModal()) {
            for (UUID id : ability.getModes().getSelectedModes()) {
                modes.append(" / mode=").append(ability.getModes().get(id));
            }
        }
        return AiAnalysis.describe(game, ability) + modes
                + (resolution == null ? "" : " / answers=" + resolution.describe())
                + (costChoice == null ? "" : alternate() ? " / " + costChoice : " / regular cost") + (payment(ability) == null ? "" : " X=" + payment(ability));
    }

    @Override
    boolean apply(Player player, Game game) {
        return apply(player, game, true);
    }

    boolean apply(Player player, Game game, boolean usePlan) {
        if (usePlan && resolution != null && player instanceof MCTSPlayer) {
            ((MCTSPlayer) player).resolution = resolution.replay();
        }
        PriorityNextAction previous = CAST.get();
        CAST.set(this);
        try {
            return player.activateAbility((ActivatedAbility) ability.copy(), game);
        } finally {
            if (previous == null) {
                CAST.remove();
            } else {
                CAST.set(previous);
            }
        }
    }
}
