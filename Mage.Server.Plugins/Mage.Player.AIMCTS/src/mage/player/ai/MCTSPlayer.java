package mage.player.ai;

import mage.Mana;
import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.common.PassAbility;
import mage.abilities.costs.mana.ManaCost;
import mage.abilities.costs.mana.VariableManaCost;
import mage.constants.AbilityType;
import mage.game.Game;
import mage.players.Player;
import mage.players.PlayerImpl;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static mage.player.ai.MCTSNextActionFactory.MAX_ACTIONS;

/** Simulation player and legal move generator. */
public class MCTSPlayer extends ComputerPlayer {
    public enum NextAction {
        PRIORITY, SELECT_ATTACKERS, SELECT_BLOCKERS
    }

    private NextAction nextAction;

    public MCTSPlayer(UUID id) {
        super(id);
    }

    public MCTSPlayer(PlayerImpl player) {
        super(player);
    }

    public MCTSPlayer(MCTSPlayer player) {
        super(player);
        nextAction = player.nextAction;
    }

    transient ResolutionChoices resolution;

    @Override
    public java.util.List<mage.MageObject> getAvailableManaProducers(Game game) {
        return PriorityNextAction.reserveTap(super.getAvailableManaProducers(game), playerId);
    }

    @Override
    public java.util.List<mage.game.permanent.Permanent> getAvailableManaProducersWithCost(Game game) {
        return PriorityNextAction.reserveTap(super.getAvailableManaProducersWithCost(game), playerId);
    }

    @Override
    public boolean chooseUse(mage.constants.Outcome outcome, String message, String second,
                             String yes, String no, Ability ability, Game game) {
        Boolean value = resolution == null || outcome == mage.constants.Outcome.AIDontUseIt ? null
                : resolution.binary(ability, game, message, second, yes, no);
        return value == null ? super.chooseUse(outcome, message, second, yes, no, ability, game) : value;
    }

    @Override
    public mage.abilities.Mode chooseMode(mage.abilities.Modes modes, Ability ability, Game game) {
        mage.abilities.Mode mode = resolution == null ? null : resolution.mode(modes, ability, game);
        return mode == null ? super.chooseMode(modes, ability, game) : mode;
    }

    @Override
    public boolean choose(mage.constants.Outcome outcome, mage.choices.Choice choice, Game game) {
        Boolean selected = PriorityNextAction.chooseCost(choice, getId());
        return selected != null ? selected : (resolution != null && resolution.menu(choice, game))
                || super.choose(outcome, choice, game);
    }

    @Override
    public int announceX(int min, int max, String message, Game game, Ability source, boolean mana) {
        Integer planned = mana ? null : PriorityNextAction.payment(source);
        return planned == null ? super.announceX(min, max, message, game, source, mana)
                : Math.max(min, Math.min(max, planned));
    }

    @Override
    public void restore(Player player) {
        if (!(player instanceof MCTSPlayer)) {
            throw new IllegalArgumentException("Wrong code usage: can't restore from player class " + player.getClass().getSimpleName());
        }
        nextAction = ((MCTSPlayer) player).nextAction;
        super.restore(player);
    }

    @Override
    public MCTSPlayer copy() {
        return new MCTSPlayer(this);
    }

    public NextAction getNextAction() {
        return nextAction;
    }

    public void setNextAction(NextAction action) {
        nextAction = action;
    }

    public List<Ability> getPlayableOptions(Game game) {
        List<Ability> result = new ArrayList<>();
        List<Ability> variants = new ArrayList<>();
        for (ActivatedAbility original : getPlayable(game, true)) {
            // The regular computer player's payment routine activates mana sources.
            if (original.getAbilityType() == AbilityType.ACTIVATED_MANA) {
                continue;
            }
            // Apply the cap after reserving a representative of each
            // original action, including those following large target sets.
            List<Ability> options = new ArrayList<>();
            Ability ability = original.copy();
            if (ability.getManaCostsToPay().getVariableCosts().isEmpty()) {
                List<Ability> payments = new ArrayList<>();
                PriorityNextAction.addPayments(ability, game, payments);
                for (Ability payment : payments) {
                    addOptions(payment, game, options);
                    if (!options.isEmpty() && variants.size() + result.size() + options.size() >= MAX_ACTIONS - 1) {
                        break;
                    }
                }
            } else {
                simulateVariableCosts(ability, options, game);
            }
            if (!options.isEmpty()) {
                result.add(options.get(0));
                for (int i = 1; i < options.size() && variants.size() + result.size() < MAX_ACTIONS - 1; i++) {
                    variants.add(options.get(i));
                }
            }
            if (result.size() >= MAX_ACTIONS - 1) {
                break;
            }
        }
        result.addAll(variants.subList(0, Math.min(variants.size(), MAX_ACTIONS - 1 - result.size())));
        result.add(new PassAbility());
        return result;
    }

    private void addOptions(Ability ability, Game game, List<Ability> result) {
        List<Ability> options = getPlayableOptions(ability, game);
        if (options.isEmpty()) {
            if (ability.canChooseTarget(game, playerId)) {
                result.add(ability);
            }
        } else {
            result.addAll(options.subList(0, Math.min(options.size(), MAX_ACTIONS - 1 - result.size())));
        }
    }

    protected void simulateVariableCosts(Ability ability, List<Ability> result, Game game) {
        Game paymentGame = game;
        if (ability.hasTapCost() && game.getPermanent(ability.getSourceId()) != null) {
            // Ask the normal mana solver with the tap already reserved. Do not
            // mutate the live source or assume it produces exactly one mana.
            paymentGame = game.createSimulationForAI();
            paymentGame.getPermanent(ability.getSourceId()).setTapped(true);
        }
        int mana = getManaAvailable(paymentGame).stream().mapToInt(Mana::count).max().orElse(0);
        for (ManaCost cost : ability.getManaCostsToPay()) {
            if (!(cost instanceof VariableManaCost) || cost.isPaid()) {
                continue;
            }
            VariableManaCost variable = (VariableManaCost) cost;
            int instances = Math.max(1, variable.getXInstancesCount());
            int available = mana - ability.getManaCostsToPay().manaValue() + variable.getReducedBy();
            int max = Math.min(variable.getMaxX(), available / instances);
            for (int x = max; x >= variable.getMinX() && result.size() < MAX_ACTIONS - 1
                    && max - x < MAX_ACTIONS; x--) {
                Ability option = ability.copy();
                int payment = Math.max(0, x * instances - variable.getReducedBy());
                // Announce X before enumerating targets. The engine adds and
                // pays the actual cost during activation, including reductions.
                option.setCostsTag("X", x);
                option.getManaCostsToPay().setX(x, payment);
                option.adjustTargets(game);
                addOptions(option, game, result);
            }
            return;
        }
        addOptions(ability, game, result);
    }
}
