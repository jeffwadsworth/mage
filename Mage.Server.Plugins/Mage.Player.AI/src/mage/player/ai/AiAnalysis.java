package mage.player.ai;

import mage.MageObject;
import mage.abilities.Ability;
import mage.abilities.PlayLandAbility;
import mage.abilities.SpellAbility;
import mage.abilities.common.PassAbility;
import mage.game.Game;
import mage.target.Target;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.StringJoiner;
import java.util.UUID;

/** Implemented only by a local exhibition duel. Simulation copies are plain duels. */
public interface AiAnalysis {
    void evaluated(List<String> rows);

    // One entry per described row, including passes and empty declarations.
    // Keep full IDs separate from the shortened labels used for display.
    default void candidate(Map<UUID, List<UUID>> assignments) {
    }

    static Set<UUID> targets(Ability play) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (UUID mode : play.getModes().getSelectedModes()) {
            for (Target target : play.getModes().get(mode).getTargets()) {
                if (!target.isNotTarget()) {
                    ids.addAll(target.getTargets());
                }
            }
        }
        for (Target target : play.getTargets()) {
            if (!target.isNotTarget()) {
                ids.addAll(target.getTargets());
            }
        }
        return ids;
    }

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
        return describe(game, play, null);
    }

    static String describe(Game game, Ability play, Integer announced) {
        Set<UUID> ids = targets(play);
        if (game instanceof AiAnalysis) {
            ((AiAnalysis) game).candidate(play instanceof PassAbility ? Collections.emptyMap()
                    : Collections.singletonMap(play.getSourceId(), new ArrayList<>(ids)));
        }
        if (play instanceof PassAbility) {
            return "Pass priority";
        }
        String source = name(game, play.getSourceId());
        String action = play instanceof PlayLandAbility ? "Play " + source
                : play instanceof SpellAbility ? "Cast " + source
                : source + " / " + play.getRule();
        StringBuilder text = new StringBuilder(action);
        // A simulation announces the amount on a copy, not the reusable action template.
        if (announced != null && !play.getManaCostsToPay().getVariableCosts().isEmpty()) {
            text.append(" X=").append(announced);
        } else {
            play.getManaCostsToPay().getVariableCosts().forEach(cost -> text.append(" X=").append(cost.getAmount()));
        }
        ids.forEach(id -> text.append(" -> ").append(name(game, id)));
        return text.toString();
    }

    static String describe(Game game, Map<UUID, List<UUID>> plan, boolean attacking) {
        if (game instanceof AiAnalysis) {
            ((AiAnalysis) game).candidate(plan);
        }
        StringJoiner text = new StringJoiner(", ");
        plan.forEach((id, targets) -> targets.forEach(target -> text.add(name(game, id)
                + (attacking ? " attacks " : " blocks ") + name(game, target))));
        return text.length() == 0 ? (attacking ? "No attacks" : "No blocks") : text.toString();
    }
}
