package mage.player.ai;

import mage.abilities.Ability;
import mage.constants.Outcome;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.players.PlayerImpl;

import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Scope the search's prompt answers to the action that requested them. */
abstract class MadPlayer extends ComputerPlayer {
    private transient Trial trial;

    MadPlayer(String name, RangeOfInfluence range) {
        super(name, range);
    }

    MadPlayer(PlayerImpl player) {
        super(player);
    }

    MadPlayer(MadPlayer player) {
        super(player);
    }

    static final class Trial {
        final UUID sourceId;
        final Boolean answer;
        final Integer amount;
        Boolean usedAnswer;
        Integer usedAmount;
        int minimum;

        Trial(Ability play, Boolean answer, Integer amount) {
            this.sourceId = play.getSourceId();
            this.answer = answer;
            this.amount = amount;
        }

        boolean matches(Ability source) {
            return source != null && Objects.equals(sourceId, source.getSourceId());
        }
    }

    boolean attempt(Trial current, BooleanSupplier action) {
        Trial previous = trial;
        trial = current;
        try {
            return action.getAsBoolean();
        } finally {
            trial = previous;
        }
    }

    @Override
    public boolean chooseUse(Outcome outcome, String message, String secondMessage, String trueText,
                             String falseText, Ability source, Game game) {
        if (trial == null || !trial.matches(source) || trial.usedAnswer != null) {
            return super.chooseUse(outcome, message, secondMessage, trueText, falseText, source, game);
        }
        trial.usedAnswer = trial.answer != null ? trial.answer
                : super.chooseUse(outcome, message, secondMessage, trueText, falseText, source, game);
        return trial.usedAnswer;
    }

    @Override
    public int announceX(int min, int max, String message, Game game, Ability source, boolean isManaPay) {
        if (trial == null || !trial.matches(source) || trial.usedAmount != null || min >= max) {
            return super.announceX(min, max, message, game, source, isManaPay);
        }
        trial.minimum = min;
        trial.usedAmount = trial.amount != null ? Math.max(min, Math.min(max, trial.amount))
                : super.announceX(min, max, message, game, source, isManaPay);
        return trial.usedAmount;
    }
}
