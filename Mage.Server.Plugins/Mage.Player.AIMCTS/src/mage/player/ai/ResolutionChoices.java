package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.Mode;
import mage.abilities.Modes;
import mage.choices.Choice;
import mage.game.Game;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** Replay answers only for the same source, turn, prompt and available options. */
final class ResolutionChoices {
    private static final int MAX_PROMPTS = 4;
    private final UUID source;
    private final int turn;
    private final List<String> prompts = new ArrayList<>();
    private final List<String> answers = new ArrayList<>();
    private final List<List<String>> branches;
    private final List<String> path;
    private int index;
    private boolean observe;
    private boolean decline;
    boolean offered;

    static ResolutionChoices opponent(boolean decline) {
        ResolutionChoices result = new ResolutionChoices(null, 0, null, null);
        result.observe = true;
        result.decline = decline;
        return result;
    }

    ResolutionChoices(UUID source, int turn, List<String> path, List<List<String>> branches) {
        this.source = source;
        this.turn = turn;
        this.path = path;
        this.branches = branches;
    }

    ResolutionChoices replay() {
        ResolutionChoices result = new ResolutionChoices(source, turn, null, null);
        result.prompts.addAll(prompts);
        result.answers.addAll(answers);
        return result;
    }

    boolean hasAnswers() {
        return !answers.isEmpty();
    }

    String describe() {
        return answers.toString();
    }

    private String answer(Game game, UUID id, String message, List<String> options) {
        if (source == null || !source.equals(id) || turn != game.getTurnNum()
                || options.size() < 2 || index >= MAX_PROMPTS) {
            return null;
        }
        String prompt = message + "|" + options;
        if (branches == null) {
            if (index >= prompts.size() || !prompts.get(index).equals(prompt)) {
                index = MAX_PROMPTS;
                return null;
            }
            return answers.get(index++);
        }
        if (index >= path.size()) {
            for (int i = 1; i < options.size() && branches.size() < 12; i++) {
                List<String> alternative = new ArrayList<>(answers);
                alternative.add(options.get(i));
                branches.add(alternative);
            }
        }
        String selected = index < path.size() ? path.get(index) : options.get(0);
        if (!options.contains(selected)) {
            return null;
        }
        prompts.add(prompt);
        answers.add(selected);
        index++;
        return selected;
    }

    Boolean binary(Ability ability, Game game, String message, String second, String yes, String no) {
        if (observe) {
            offered = true;
            return decline ? Boolean.FALSE : null;
        }
        if (ability == null) {
            return null;
        }
        String first = yes == null ? "yes" : yes;
        String last = no == null ? "no" : no;
        String value = answer(game, ability.getSourceId(), message + "|" + second, Arrays.asList(first, last));
        return value == null ? null : value.equals(first);
    }

    boolean menu(Choice choice, Game game) {
        // ChoiceColor also marks ordinary spell effects as mana choices.
        // Exclude mana payment by activation context, not by color alone.
        int count = choice.isKeyChoice() ? choice.getKeyChoices().size() : choice.getChoices().size();
        if (count < 2 || count > 64 || game.getStack().isEmpty()
                || choice.isManaColorChoice() && PriorityNextAction.activating()) {
            return false;
        }
        List<String> options = new ArrayList<>(choice.isKeyChoice()
                ? choice.getKeyChoices().keySet() : choice.getChoices());
        String selected = answer(game, game.getStack().peek().getSourceId(),
                choice.getMessage() + (choice.isKeyChoice() ? choice.getKeyChoices().toString() : ""), options);
        if (selected == null) {
            return false;
        }
        if (choice.isKeyChoice()) {
            choice.setChoiceByKey(selected);
        } else {
            choice.setChoice(selected);
        }
        return choice.isChosen();
    }

    Mode mode(Modes modes, Ability ability, Game game) {
        if (ability == null || modes.getSelectedModes().size() >= modes.getMaxModes(game, ability)) {
            return null;
        }
        List<Mode> available = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (Mode mode : modes.getAvailableModes(ability, game)) {
            if ((modes.isMayChooseSameModeMoreThanOnce() || !modes.getSelectedModes().contains(mode.getId()))
                    && mode.getTargets().canChoose(ability.getControllerId(), ability, game)) {
                available.add(mode);
                keys.add(mode.getId().toString());
            }
        }
        String selected = answer(game, ability.getSourceId(), "mode", keys);
        return selected == null ? null : available.get(keys.indexOf(selected));
    }
}
