package mage.player.ai;

import mage.game.Game;
import mage.game.permanent.Permanent;
import mage.players.Player;

import java.util.UUID;

/** Evidence collected while the engine settles one candidate on a private copy. */
final class ResolutionAudit {
    final UUID source;
    UUID selected;
    boolean missingChoice;
    boolean failedContinuation;

    ResolutionAudit(UUID source) {
        this.source = source;
    }

    static boolean pending(Game game, UUID source) {
        return game.getState().getDelayed().stream().anyMatch(d -> source.equals(d.getSourceId())
                && d.getDuration() == mage.constants.Duration.EndOfTurn && d.getTriggerOnlyOnce());
    }

    static boolean triggered(Game game, UUID source) {
        return game.getStack().stream().anyMatch(s -> source.equals(s.getSourceId())
                && s.getStackAbility() instanceof mage.abilities.DelayedTriggeredAbility);
    }

    boolean wasted(Game before, Game after, UUID actor) {
        if (after.checkIfGameIsOver()) {
            return false;
        }
        if (failedContinuation) {
            return true;
        }
        // Do not give the mere presence of a new object credit for a failed
        // choice. Retain independent contributions and changes elsewhere.
        Permanent entered = after.getPermanent(source);
        if (!missingChoice && (entered != null || before.getCard(source) == null
                || !before.getCard(source).isPermanent(before))) {
            return false;
        }
        if (entered != null && (entered.getPower().getValue() != 0 || entered.getToughness().getValue() != 0
                || !entered.getCounters(after).isEmpty())) {
            return false;
        }
        if (before.getState().getDelayed().size() != after.getState().getDelayed().size()) {
            return false;
        }
        for (Player old : before.getPlayers().values()) {
            UUID id = old.getId();
            Player now = after.getPlayer(id);
            if (now == null || old.getLife() != now.getLife()
                    || old.getLibrary().size() != now.getLibrary().size()
                    || old.getHand().size() - (old.getHand().contains(source) ? 1 : 0) != now.getHand().size()
                    || before.getBattlefield().getAllActivePermanents(id).size()
                    != after.getBattlefield().getAllActivePermanents(id).size()
                    - (entered != null && id.equals(entered.getControllerId()) ? 1 : 0)) {
                return false;
            }
        }
        for (Permanent old : before.getBattlefield().getAllActivePermanents()) {
            Permanent now = after.getPermanent(old.getId());
            if (now == null || !old.getControllerId().equals(now.getControllerId())
                    || old.getPower().getValue() != now.getPower().getValue()
                    || old.getToughness().getValue() != now.getToughness().getValue()
                    || old.getDamage() != now.getDamage()
                    || old.getCounters(before).getTotalCount() != now.getCounters(after).getTotalCount()
                    || !actor.equals(old.getControllerId()) && old.isTapped() != now.isTapped()) {
                return false;
            }
        }
        return true;
    }
}
