package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.PlayLandAbility;
import mage.abilities.SpellAbility;
import mage.abilities.common.PassAbility;
import mage.constants.RangeOfInfluence;
import mage.game.Game;
import mage.game.events.GameEvent;
import mage.player.ai.mad.optimizers.TreeOptimizer;
import mage.player.ai.mad.optimizers.impl.*;
import mage.players.Player;
import mage.target.Target;
import mage.util.ThreadUtils;
import mage.util.XmageThreadFactory;
import org.apache.log4j.Logger;

import java.util.*;
import java.util.concurrent.*;

/** Shared search and execution for MAD. */
public class ComputerPlayer6 extends ComputerPlayer {
    private static final Logger logger = Logger.getLogger(ComputerPlayer6.class);
    private static final ExecutorService workers = Executors.newFixedThreadPool(
            COMPUTER_MAX_THREADS_FOR_SIMULATIONS, new XmageThreadFactory(ThreadUtils.THREAD_PREFIX_AI_SIMULATION_MAD));
    private static final List<TreeOptimizer> optimizers = Arrays.asList(new WrongCodeUsageOptimizer(),
            new LevelUpOptimizer(), new EquipOptimizer(), new DiscardCardOptimizer(), new OutcomeOptimizer());

    private final int maxDepth;
    private int maxThinkTimeSecs;
    private int cacheTurn = -1;
    private final Set<String> actionCache = new HashSet<>();

    public ComputerPlayer6(String name, RangeOfInfluence range, int skill) {
        super(name, range);
        maxDepth = Math.max(4, skill);
        maxThinkTimeSecs = Math.max(1, skill * 3);
    }

    public ComputerPlayer6(final ComputerPlayer6 player) {
        super(player);
        maxDepth = player.maxDepth;
        maxThinkTimeSecs = player.maxThinkTimeSecs;
        cacheTurn = player.cacheTurn;
        actionCache.addAll(player.actionCache);
    }

    public void setMaxThinkTimeSecs(int seconds) {
        maxThinkTimeSecs = seconds;
    }

    @Override
    public ComputerPlayer6 copy() {
        return new ComputerPlayer6(this);
    }

    private MadTurnSearch.Result search(Game game, UUID actor, Boolean attack) {
        int seconds = COMPUTER_DISABLE_TIMEOUT_IN_GAME_SIMULATIONS ? 3600 : maxThinkTimeSecs;
        MadTurnSearch search = new MadTurnSearch(actor, 768, Math.min(seconds, 3), attack != null);
        // Never let a timed-out worker retain or modify the live match.
        Game initial = game.createSimulationForAI();
        initial.setGameOptions(game.getOptions().copy());
        Future<?> task = workers.submit(() -> search.search(initial, attack, maxDepth));
        try {
            task.get(seconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            if (isTestMode() && isFastFailInTestMode()) {
                throw new IllegalStateException("MAD simulation failed", e.getCause());
            }
            logger.error("MAD simulation failed", e.getCause());
        }
        return search.best();
    }

    @Override
    public boolean priority(Game game) {
        game.resumeTimer(getTurnControlledBy());
        try {
            game.getState().setPriorityPlayerId(playerId);
            game.firePriorityEvent(playerId);
            if (cacheTurn != game.getTurnNum()) {
                cacheTurn = game.getTurnNum();
                actionCache.clear();
            }
            MadTurnSearch.Result result = search(game, playerId, null);
            if (result != null && !(result.play instanceof PassAbility)) {
                Ability play = result.play;
                String key = game.getState().getValue(true, game) + getManaPool() + result.key();
                if (actionCache.add(key) && perform(game, this, play.copy())) {
                    // Retain priority, including the option of responding to our own spell.
                    return true;
                }
            }
            pass(game);
            return false;
        } finally {
            game.pauseTimer(getTurnControlledBy());
        }
    }

    static boolean perform(Game game, Player player, Ability ability) {
        for (Target target : ability.getTargets()) {
            for (UUID id : target.getTargets()) {
                target.updateTarget(id, game);
                if (!target.isNotTarget()) {
                    game.addSimultaneousEvent(GameEvent.getEvent(GameEvent.EventType.TARGETED, id, ability, ability.getControllerId()));
                }
            }
        }
        return player.activateAbility((ActivatedAbility) ability, game);
    }

    @Override
    public void selectAttackers(Game game, UUID actor) {
        declare(game, actor, true);
    }

    @Override
    public void selectBlockers(Ability source, Game game, UUID actor) {
        declare(game, actor, false);
    }

    private void declare(Game game, UUID actor, boolean attack) {
        MadTurnSearch.Result result = search(game, actor, attack);
        if (result != null) {
            MadTurnSearch.apply(game, actor, attack, result.plan);
        }
    }

    static void optimize(Game game, List<Ability> allActions) {
        for (TreeOptimizer optimizer : optimizers) {
            optimizer.optimize(game, allActions);
        }
        allActions.sort(Comparator.comparingInt(ComputerPlayer6::order).thenComparing(a -> a.getRule()));
    }

    private static int order(Ability action) {
        if (action instanceof PassAbility) {
            return 0;
        }
        if (action instanceof PlayLandAbility) {
            return 1;
        }
        return action instanceof SpellAbility ? 2 : 3;
    }
}
