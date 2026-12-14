package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.PlayLandAbility;
import mage.abilities.common.PassAbility;
import mage.game.Game;
import mage.players.Player;
import mage.target.Target;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

final class PriorityNextAction extends MCTSNodeNextAction {
    private final ActivatedAbility ability;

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
            actions.add(new PriorityNextAction(player.getId(), (ActivatedAbility) option));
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
        return AiAnalysis.describe(game, ability);
    }

    @Override
    boolean apply(Player player, Game game) {
        return player.activateAbility((ActivatedAbility) ability.copy(), game);
    }
}
