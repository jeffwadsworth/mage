package mage.player.ai;

import mage.MageObject;
import mage.abilities.Ability;
import mage.abilities.PlayLandAbility;
import mage.abilities.SpellAbility;
import mage.abilities.common.PassAbility;
import mage.game.Game;
import mage.target.Target;

import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

/** Implemented only by a local exhibition duel. Simulation copies are plain duels. */
public interface AiAnalysis {
    void evaluated(List<String> rows);

    static String name(Game game, UUID id) {
        if (id == null) {
            return "Unknown";
        }
        if (game.getPlayer(id) != null) {
            return game.getPlayer(id).getName();
        }
        MageObject object = game.getObject(id);
        return (object == null ? "Object" : object.getName()) + " [" + id.toString().substring(0, 3) + "]";
    }

    static String describe(Game game, Ability play) {
        if (play instanceof PassAbility) {
            return "Pass priority";
        }
        String source = name(game, play.getSourceId());
        String action = play instanceof PlayLandAbility ? "Play " + source
                : play instanceof SpellAbility ? "Cast " + source
                : source + " / " + play.getRule();
        StringBuilder text = new StringBuilder(action);
        play.getManaCostsToPay().getVariableCosts().forEach(cost -> text.append(" X=").append(cost.getAmount()));
        for (Target target : play.getTargets()) {
            for (UUID id : target.getTargets()) {
                text.append(" -> ").append(name(game, id));
            }
        }
        return text.toString();
    }

    static String describe(Game game, Map<UUID, List<UUID>> plan, boolean attacking) {
        StringJoiner text = new StringJoiner(", ");
        plan.forEach((id, targets) -> targets.forEach(target -> text.add(name(game, id)
                + (attacking ? " attacks " : " blocks ") + name(game, target))));
        return text.length() == 0 ? (attacking ? "No attacks" : "No blocks") : text.toString();
    }
}
