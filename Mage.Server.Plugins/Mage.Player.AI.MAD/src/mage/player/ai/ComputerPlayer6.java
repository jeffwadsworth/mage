package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.PlayLandAbility;
import mage.abilities.SpellAbility;
import mage.abilities.common.PassAbility;
import mage.constants.RangeOfInfluence;
import mage.constants.PhaseStep;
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
public class ComputerPlayer6 extends MadPlayer {
    // Preserve existing serialized replays when adding analysis helpers.
    private static final long serialVersionUID = 1330156215897342326L;
    private static final Logger logger = Logger.getLogger(ComputerPlayer6.class);
    private static final ExecutorService workers = Executors.newFixedThreadPool(
            COMPUTER_MAX_THREADS_FOR_SIMULATIONS, new XmageThreadFactory(ThreadUtils.THREAD_PREFIX_AI_SIMULATION_MAD));
    private static final List<TreeOptimizer> optimizers = Arrays.asList(new WrongCodeUsageOptimizer(),
            new LevelUpOptimizer(), new EquipOptimizer(), new DiscardCardOptimizer(), new OutcomeOptimizer());

    private final int maxDepth;
    private int maxThinkTimeSecs;
    // Search history is private to the live player. Copies for simulations
    // and rollback must not spend the live clock or publish old decisions.
    private transient TurnBudget budget;
    private transient boolean hasDecision;

    static final class TurnBudget {
        final UUID gameId;
        final int turn;
        long remaining;
        final Map<String, String> hints = new LinkedHashMap<>();
        final Map<String, Integer> scores = new LinkedHashMap<>();

        TurnBudget(UUID gameId, int turn, int seconds) {
            this.gameId = gameId;
            this.turn = turn;
            remaining = TimeUnit.SECONDS.toNanos(Math.max(1, seconds));
        }

        long allocate(PhaseStep step, boolean combat, boolean stack) {
            boolean early = step == PhaseStep.UPKEEP || step == PhaseStep.DRAW;
            // Preserve a share of the remaining clock for later decisions.
            long slice = combat ? 1200 : stack ? 650 : early ? 160 : 600;
            long share = remaining / (combat ? 2 : stack ? 3 : early ? 10 : 4);
            return Math.min(remaining, Math.min(TimeUnit.MILLISECONDS.toNanos(slice),
                    Math.max(TimeUnit.MILLISECONDS.toNanos(50), share)));
        }

        void spend(long nanos) {
            remaining = Math.max(0L, remaining - nanos);
        }
    }
    private final Set<String> actionCache = new HashSet<>();

    public ComputerPlayer6(String name, RangeOfInfluence range, int skill) {
        super(name, range);
        setStrategy(StrategicPlan.serverDefaults());
        maxDepth = Math.max(4, skill);
        maxThinkTimeSecs = Math.max(1, skill * 3);
    }

    public ComputerPlayer6(final ComputerPlayer6 player) {
        super(player);
        maxDepth = player.maxDepth;
        maxThinkTimeSecs = player.maxThinkTimeSecs;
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
        if (budget == null || budget.turn != game.getTurnNum() || !budget.gameId.equals(game.getId())) {
            budget = new TurnBudget(game.getId(), game.getTurnNum(), strategy == null ? Math.min(4, maxThinkTimeSecs) : strategy.seconds);
            actionCache.clear();
        }
        long start = System.nanoTime();
        long slice = budget.allocate(game.getTurnStepType(), attack != null, !game.getStack().isEmpty());
        if (strategy != null) {
            slice = Math.min(budget.remaining, slice * strategy.seconds / 4);
        }
        if (slice == 0) {
            return null;
        }
        // Leave time for class loading on the first decision, while reserving
        // at least half the initial clock for subsequent searches.
        if (!hasDecision) {
            slice = Math.max(slice, Math.min(budget.remaining / 2, TimeUnit.MILLISECONDS.toNanos(1400)));
        }
        MadTurnSearch search = new MadTurnSearch(actor, 768, start + slice, attack != null, budget.hints);
        boolean recording = mage.game.GameStates.analyzing(game);
        if (game instanceof AiAnalysis || recording) {
            search.enableAnalysis();
        }
        search.loadScores(budget.scores);
        // Never let a timed-out worker retain or modify the live match.
        Game initial = game.createSimulationForAI();
        initial.setGameOptions(game.getOptions().copy());
        Future<?> task = workers.submit(() -> search.search(initial, attack, strategy == null ? maxDepth : strategy.actions));
        try {
            // Allow a running engine operation to finish, subject to the shared clock.
            long limit = Math.min(budget.remaining, slice + TimeUnit.MILLISECONDS.toNanos(150));
            task.get(Math.max(1L, limit - (System.nanoTime() - start)), TimeUnit.NANOSECONDS);
            search.saveHints(budget.hints);
            search.saveScores(budget.scores);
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
        } finally {
            budget.spend(System.nanoTime() - start);
        }
        MadTurnSearch.Result best = search.best();
        hasDecision |= best != null;
        if (best != null && (game instanceof AiAnalysis || recording)) {
            List<String> rows = new ArrayList<>();
            if (strategy != null && best.line != null) {
                projection("Projected continuation / " + best.line);
            }
            rows.add(describe(game, best, attack));
            for (MadTurnSearch.Result move : best.alternatives) {
                rows.add(describe(game, move, attack));
            }
            if (game instanceof AiAnalysis) {
                ((AiAnalysis) game).evaluated(rows);
            } else {
                String details = rankedOptions(best, rows);
                if (best.line != null) {
                    details += "\n\nProjected continuation\n" + best.line;
                }
                game.getGameStates().record(game, actor, "MAD",
                        attack == null ? "Priority" : attack ? "Attack" : "Block", details);
            }
        }
        return best;
    }

    static String rankedOptions(MadTurnSearch.Result best, List<String> rows) {
        List<MadTurnSearch.Result> moves = new ArrayList<>();
        moves.add(best);
        moves.addAll(best.alternatives);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < moves.size(); i++) {
            order.add(i);
        }
        order.sort(Comparator.comparingInt((Integer i) -> moves.get(i).value).reversed());
        StringJoiner result = new StringJoiner("\n\n");
        for (int i = 0; i < Math.min(5, order.size()); i++) {
            int index = order.get(i);
            result.add((i + 1) + ". " + (index == 0 ? "Selected   " : "") + rows.get(index));
        }
        return result.toString();
    }

    private String describe(Game game, MadTurnSearch.Result move, Boolean attack) {
        return move.value + " pts   " + (strategy == null ? "" : "D" + move.depth + "   ") + (move.play == null
                ? AiAnalysis.describe(game, move.plan, Boolean.TRUE.equals(attack))
                : AiAnalysis.describe(game, move.play, move.amount));
    }

    @Override
    public boolean priority(Game game) {
        game.resumeTimer(getTurnControlledBy());
        try {
            game.getState().setPriorityPlayerId(playerId);
            game.firePriorityEvent(playerId);
            MadTurnSearch.Result result = search(game, playerId, null);
            if (result != null && !(result.play instanceof PassAbility)) {
                Ability play = result.play;
                String key = game.getState().getValue(true, game) + getManaPool() + result.key();
                if (actionCache.add(key) && attempt(result.trial(), () -> perform(game, this, play.copy()))) {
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
