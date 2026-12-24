package mage.player.ai;

import mage.MageObject;
import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.Mode;
import mage.abilities.common.PassAbility;
import mage.abilities.costs.mana.ManaCost;
import mage.abilities.costs.mana.ManaCostsImpl;
import mage.abilities.costs.mana.VariableManaCost;
import mage.abilities.effects.Effect;
import mage.abilities.effects.common.continuous.BoostTargetEffect;
import mage.abilities.effects.common.continuous.GainAbilityTargetEffect;
import mage.abilities.effects.common.counter.AddCountersTargetEffect;
import mage.cards.Card;
import mage.cards.Cards;
import mage.constants.Zone;
import mage.constants.Outcome;
import mage.game.Game;
import mage.game.match.MatchPlayer;
import mage.game.permanent.Permanent;
import mage.players.Player;
import mage.players.PlayerImpl;
import mage.target.Target;
import mage.target.TargetAmount;
import mage.target.TargetCard;
import mage.target.common.TargetCardInLibrary;
import org.apache.log4j.Logger;

import java.util.*;

/**
 * AI: helper class to simulate games with computer bot (each player replaced by simulated)
 *
 * @author BetaSteward_at_googlemail.com, JayDi85
 */
public final class SimulatedPlayer2 extends MadPlayer {

    private static final Logger logger = Logger.getLogger(SimulatedPlayer2.class);

    // A search only improves the next draw while the selected card is still on top.
    private UUID searchedCard;
    private UUID choiceAbility;
    private final Set<UUID> selected = new HashSet<>();

    // Observe only choices already offered to this player. The selected
    // object may enter the hand directly, or the same resolution may draw
    // a replacement after the player rejects all the offered options.
    private void observeChoice(Cards cards, TargetCard target, Ability source, Game game) {
        if (source == null || cards == null || cards.size() < 2) {
            return;
        }
        for (UUID id : cards) {
            if (game.getState().getZone(id) != Zone.LIBRARY || !getId().equals(game.getOwnerId(id))) {
                return;
            }
        }
        choiceAbility = source.getId();
        selected.addAll(target.getTargets());
    }

    @Override
    public boolean choose(Outcome outcome, Cards cards, TargetCard target, Ability source, Game game) {
        boolean result = super.choose(outcome, cards, target, source, game);
        observeChoice(cards, target, source, game);
        return result;
    }

    @Override
    public boolean chooseTarget(Outcome outcome, Cards cards, TargetCard target, Ability source, Game game) {
        boolean result = super.chooseTarget(outcome, cards, target, source, game);
        observeChoice(cards, target, source, game);
        return result;
    }

    @Override
    public int drawCards(int num, Ability source, Game game, mage.game.events.GameEvent event) {
        if (choiceAbility == null || source == null || !choiceAbility.equals(source.getId())) {
            return super.drawCards(num, source, game, event);
        }
        choiceAbility = null;
        Set<UUID> before = new HashSet<>(getHand());
        int drawn = super.drawCards(num, source, game, event);
        if (drawn > 0) {
            getHand().stream().filter(id -> !before.contains(id)).forEach(selected::add);
        }
        return drawn;
    }

    @Override
    public boolean searchLibrary(TargetCardInLibrary target, Ability source, Game game, UUID targetPlayerId) {
        boolean found = super.searchLibrary(target, source, game, targetPlayerId);
        if (found && getId().equals(targetPlayerId) && !target.getTargets().isEmpty()) {
            searchedCard = target.getFirstTarget();
        }
        return found;
    }

    boolean hasSelectedDraw(Game game) {
        if (!selected.isEmpty() && !Collections.disjoint(selected, getHand())) {
            return true;
        }
        if (searchedCard == null || getLibrary().size() == 0) {
            return false;
        }
        Card top = getLibrary().getFromTop(game);
        return top != null && searchedCard.equals(top.getId());
    }

    private boolean isSimulatedPlayer;
    private Player originalPlayer; // copy of the original player, source of choices/results in tests

    public SimulatedPlayer2(Player originalPlayer, boolean isSimulatedPlayer) {
        super((PlayerImpl) originalPlayer.getRealPlayer());
        this.originalPlayer = originalPlayer.copy();
        this.isSimulatedPlayer = isSimulatedPlayer;
        this.matchPlayer = new MatchPlayer(originalPlayer.getMatchPlayer(), this);
    }

    public SimulatedPlayer2(final SimulatedPlayer2 player) {
        super(player);
        this.searchedCard = player.searchedCard;
        choiceAbility = player.choiceAbility;
        selected.addAll(player.selected);
        this.isSimulatedPlayer = player.isSimulatedPlayer;
        this.originalPlayer = player.originalPlayer.copy();
    }

    @Override
    public void restore(Player player) {
        if (!(player instanceof SimulatedPlayer2)) {
            throw new IllegalArgumentException("Wrong code usage: can't restore from player class " + player.getClass().getSimpleName());
        }
        SimulatedPlayer2 simPlayer = (SimulatedPlayer2) player;
        this.isSimulatedPlayer = simPlayer.isSimulatedPlayer;
        this.originalPlayer = simPlayer.originalPlayer.copy();
        super.restore(simPlayer);
        this.searchedCard = simPlayer.searchedCard;
        choiceAbility = simPlayer.choiceAbility;
        selected.clear();
        selected.addAll(simPlayer.selected);
    }

    @Override
    public SimulatedPlayer2 copy() {
        return new SimulatedPlayer2(this);
    }

    /**
     * Find all playable abilities with all possible targets (targets already selected in ability)
     */
    public List<Ability> simulatePriority(Game game) {
        List<Ability> allActions = simulateOptions(game);

        if (logger.isTraceEnabled()) {
            for (Ability a : allActions) {
                logger.info("ability==" + a);
                if (!a.getTargets().isEmpty()) {
                    MageObject mageObject = game.getObject(a.getFirstTarget());
                    if (mageObject != null) {
                        logger.info("   target=" + mageObject.getName());
                    } else {
                        Player player = game.getPlayer(a.getFirstTarget());
                        if (player != null) {
                            logger.info("   target=" + player.getName());
                        }
                    }
                }
            }
        }

        // possible actions
        Collections.reverse(allActions);

        // pass action
        allActions.add(new PassAbility());

        return allActions;
    }

    private List<Ability> simulateOptions(Game game) {
        List<Ability> allActions = new ArrayList<>();
        List<ActivatedAbility> playables = game.getPlayer(playerId).getPlayable(game, isSimulatedPlayer);
        for (ActivatedAbility ability : playables) {
            // The engine also scans all hands for effects such as Sen Triplets.
            if (!isSimulatedPlayer && game.getState().getZone(ability.getSourceId()) == Zone.HAND) {
                continue;
            }
            if (ability.isManaAbility()) {
                continue;
            }
            List<Ability> options = game.getPlayer(playerId).getPlayableOptions(ability, game);
            options = optimizeOptions(game, options, ability);
            if (options.isEmpty()) {
                allActions.add(ability);
            } else {
                allActions.addAll(options);
            }
        }
        // Filter after expanding options, including the untargeted fallback.
        // Dropping the last option earlier would reintroduce the raw ability.
        Set<UUID> opponents = game.getOpponents(playerId);
        allActions.removeIf(play -> helpsOpponent(play, opponents, game));
        return allActions;
    }

    private static boolean helpsOpponent(Ability play, Set<UUID> opponents, Game game) {
        if (play.getModes().getSelectedModes().isEmpty()) {
            return helpsOpponent(play.getModes().getMode(), opponents, game);
        }
        for (UUID id : play.getModes().getSelectedModes()) {
            if (helpsOpponent(play.getModes().get(id), opponents, game)) {
                return true;
            }
        }
        return false;
    }

    private static boolean helpsOpponent(Mode mode, Set<UUID> opponents, Game game) {
        if (mode == null || mode.getTargets().isEmpty() || mode.getEffects().isEmpty()) {
            return false;
        }
        // Generic Benefit may describe the caster (e.g. Ride Down destroys
        // the target). Require recipient-specific effects in that case.
        for (Effect effect : mode.getEffects()) {
            Outcome outcome = effect.getOutcome();
            if (!outcome.isGood() || outcome.anyTargetHasSameValue() || outcome == Outcome.Neutral
                    || (outcome == Outcome.Benefit && !(effect instanceof BoostTargetEffect)
                    && !(effect instanceof GainAbilityTargetEffect) && !(effect instanceof AddCountersTargetEffect))) {
                return false;
            }
        }
        for (Target target : mode.getTargets()) {
            if (target.isNotTarget()) {
                continue;
            }
            if (!target.isChosen(game)) {
                return true;
            }
            for (UUID id : target.getTargets()) {
                Permanent permanent = game.getPermanent(id);
                if (opponents.contains(permanent == null ? id : permanent.getControllerId())) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    protected void addVariableXOptions(List<Ability> options, Ability ability, int targetNum, Game game) {
        // calculate the mana that can be used for the x part
        int numAvailable = getAvailableManaProducers(game).size() - ability.getManaCosts().manaValue();

        if (numAvailable > 0) {
            // check if variable mana costs is included and get the multiplier
            VariableManaCost variableManaCost = null;
            for (ManaCost cost : ability.getManaCostsToPay()) {
                if (cost instanceof VariableManaCost && !cost.isPaid()) {
                    variableManaCost = (VariableManaCost) cost;
                    break; // only one VariableManCost per spell (or is it possible to have more?)
                }
            }
            if (variableManaCost != null) {
                int xInstancesCount = variableManaCost.getXInstancesCount();

                for (int mana = variableManaCost.getMinX(); mana <= numAvailable; mana++) {
                    if (mana % xInstancesCount == 0) { // use only values dependant from multiplier
                        // find possible X value to pay
                        int xAnnounceValue = mana / xInstancesCount;
                        Ability newAbility = ability.copy();
                        VariableManaCost varCost = null;
                        for (ManaCost cost : newAbility.getManaCostsToPay()) {
                            if (cost instanceof VariableManaCost && !cost.isPaid()) {
                                varCost = (VariableManaCost) cost;
                                break; // only one VariableManCost per spell (or is it possible to have more?)
                            }
                        }
                        // find real X value after replace events
                        newAbility.addManaCostsToPay(new ManaCostsImpl<>(new StringBuilder("{").append(xAnnounceValue).append('}').toString()));
                        newAbility.getManaCostsToPay().setX(xAnnounceValue, xAnnounceValue * xInstancesCount);
                        if (varCost != null) {
                            varCost.setPaid();
                        }
                        newAbility.adjustTargets(game);
                        // add the different possible target option for the specific X value
                        if (newAbility.getTargets().getNextUnchosen(game) != null) {
                            addTargetOptions(options, newAbility, targetNum, game);
                        }
                    }

                }
            }

        }
    }

    protected List<Ability> optimizeOptions(Game game, List<Ability> options, Ability ability) {
        if (options.isEmpty()) {
            return options;
        }

        options.removeIf(option -> !option.getTargets().isChosen(game));
        boolean good = false;
        boolean bad = false;
        for (Effect effect : ability.getEffects()) {
            if (effect.getOutcome().isGood()) {
                good = true;
            } else {
                bad = true;
            }
        }
        if (good != bad && options.size() > 1) {
            // simulatePriority reverses this list. Try conventional targets
            // first, but keep legal alternatives such as damaging our own
            // creature to trigger an ability.
            Set<UUID> opponents = game.getOpponents(playerId, true);
            boolean beneficial = good;
            boolean damage = ability.getEffects().stream().anyMatch(e -> e.getOutcome() == Outcome.Damage);
            options.sort(Comparator.comparingInt((Ability option) -> {
                int score = 0;
                for (Target target : option.getTargets()) {
                    for (UUID id : target.getTargets()) {
                        Permanent permanent = game.getPermanent(id);
                        UUID owner = permanent == null ? id : permanent.getControllerId();
                        if (opponents.contains(owner) == beneficial) {
                            score--;
                        }
                    }
                }
                return score;
            }).thenComparingInt(option -> damage ? damageOrder(game, option, opponents) : 0)
                    .thenComparingInt(option -> beneficial && option.getTargets().size() == 1
                    && option.getTargets().get(0) instanceof TargetAmount
                    ? option.getTargets().get(0).getTargets().size() : 0));
        }
        return options;
    }

    // Wide damage splits can exceed the clock before the first iteration
    // completes. Try lethal, then efficient removals and spare face damage.
    // The actual game simulation still decides prevention and triggers.
    private static int damageOrder(Game game, Ability option, Set<UUID> opponents) {
        int score = 0;
        for (Target target : option.getTargets()) {
            if (!(target instanceof TargetAmount)) {
                continue;
            }
            for (UUID id : target.getTargets()) {
                int amount = target.getTargetAmount(id);
                Permanent creature = game.getPermanent(id);
                if (opponents.contains(id)) {
                    score += amount >= game.getPlayer(id).getLife() ? 10000 : amount;
                } else if (creature != null && creature.isCreature(game)
                        && opponents.contains(creature.getControllerId())
                        && amount >= creature.getToughness().getValue() - creature.getDamage()) {
                    score += 100;
                }
            }
        }
        return score;
    }

    @Override
    public void selectAttackers(Game game, UUID actor) {
        if (game.getCustomData() instanceof MadTurnSearch) {
            ((MadTurnSearch) game.getCustomData()).request(game, actor, true);
        }
    }

    @Override
    public void selectBlockers(Ability source, Game game, UUID actor) {
        if (game.getCustomData() instanceof MadTurnSearch) {
            ((MadTurnSearch) game.getCustomData()).request(game, actor, false);
        }
    }

    @Override
    public boolean priority(Game game) {
        if (game.getCustomData() instanceof MadTurnSearch) {
            ((MadTurnSearch) game.getCustomData()).priority(game, playerId);
        } else {
            pass(game);
        }
        return false;
    }

    @Override
    public boolean flipCoinResult(Game game) {
        // same random results set up support in AI tests, see TestComputerPlayer for docs
        return originalPlayer.flipCoinResult(game);
    }

    @Override
    public int rollDieResult(int sides, Game game) {
        // same random results set up support in AI tests, see TestComputerPlayer for docs
        return originalPlayer.rollDieResult(sides, game);
    }
}
