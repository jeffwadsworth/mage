package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.StaticAbility;
import mage.abilities.ActivatedAbilityImpl;
import mage.abilities.effects.ContinuousEffect;
import mage.abilities.effects.Effect;
import mage.abilities.effects.common.continuous.BoostSourceEffect;
import mage.abilities.effects.common.continuous.BoostTargetEffect;
import mage.constants.Duration;
import mage.constants.TimingRule;
import mage.constants.Zone;
import mage.cards.Card;
import mage.counters.CounterType;
import mage.abilities.common.PassAbility;
import mage.constants.PhaseStep;
import mage.abilities.effects.RestrictionEffect;
import mage.game.Game;
import mage.game.combat.CombatGroup;
import mage.game.permanent.Permanent;
import mage.player.ai.score.ArtificialScoringSystem;
import mage.player.ai.score.GameStateEvaluator2;
import mage.players.Player;
import mage.target.Target;

import java.util.*;

/**
 * One search per live decision. Mandatory events, priority order, stack
 * resolution and cleanup belong to the engine. Pause only where a player
 * has a choice, then resume a private copy for each alternative.
 */
final class MadTurnSearch {
    private final UUID perspective;
    private final long deadline;
    private int remaining;
    private final int width;
    private StrategicPlan strategy;
    private final Set<UUID> existingBattles = new HashSet<>();
    private int firstTurn;
    private int iteration;
    private boolean horizon;
    private String continuation;
    private int depthLeft;
    private int priorities;
    private boolean throughDamage;
    private boolean resolving;
    private boolean resolved;
    private Decision pending;
    private boolean deeper;
    private boolean interrupted;
    private boolean completedDepth;
    private Integer rootPass;
    private final Set<String> path = new HashSet<>();
    private volatile Result published;
    private List<Result> ranking;

    void enableAnalysis() {
        ranking = new ArrayList<>();
    }

    private void publish(Result best) {
        if (ranking != null) {
            List<Result> sorted = new ArrayList<>(ranking);
            sorted.sort(Comparator.comparingInt((Result r) -> r.value).reversed());
            List<Result> top = new ArrayList<>();
            for (Result candidate : sorted) {
                if (candidate.play != best.play || candidate.plan != best.plan) {
                    top.add(candidate);
                    if (top.size() == 4) {
                        break;
                    }
                }
            }
            // Publish a fresh snapshot. A timeout may leave the worker running.
            Result snapshot = best.scored(best.value);
            snapshot.line = best.line;
            best = snapshot;
            best.alternatives = top;
        }
        best.depth = iteration;
        for (Result move : best.alternatives) {
            move.depth = iteration;
        }
        published = best;
    }
    // Scores from other windows are estimates only. Never execute cached
    // actions or treat a summary match as proof that two states are equal.
    private final Map<String, Integer> estimates = new LinkedHashMap<>();
    private final Map<String, Integer> completed = new LinkedHashMap<>();
    private boolean race;
    private int scoreHits;

    int scoreHits() {
        return scoreHits;
    }
    private final Map<String, String> preferred;
    private boolean checkDefense;
    private boolean preview;
    static final int RESOLUTION_ONLY = -1;
    private boolean hasFallback;
    private UUID setupSource;
    private boolean pendingSetup;
    private boolean usedSetup;
    private final Set<String> wasted = new HashSet<>();
    private boolean priorityPreview;
    private boolean previewContinuation;
    private boolean counterattack;
    private boolean finishProbe;
    private boolean compareMain;
    private boolean awaitingMain;
    private boolean combatFinished;
    private boolean checkingTransition;
    private boolean reserveReply;
    private Integer passiveScore;
    private final Set<UUID> originalDelayed = new HashSet<>();

    void loadScores(Map<String, Integer> history) {
        estimates.putAll(history);
    }

    void saveScores(Map<String, Integer> history) {
        for (Map.Entry<String, Integer> entry : completed.entrySet()) {
            history.remove(entry.getKey());
            history.put(entry.getKey(), entry.getValue());
        }
        while (history.size() > 128) {
            history.remove(history.keySet().iterator().next());
        }
    }

    void saveHints(Map<String, String> hints) {
        // Only keep move identifiers, never a reference to the simulated game.
        hints.clear();
        int skip = preferred.size() - 128;
        for (Map.Entry<String, String> entry : preferred.entrySet()) {
            if (skip-- <= 0) {
                hints.put(entry.getKey(), entry.getValue());
            }
        }
    }

    MadTurnSearch(UUID perspective, int nodes, long deadline, boolean combat, Map<String, String> hints) {
        this.perspective = perspective;
        remaining = nodes;
        width = combat ? 128 : 16;
        this.deadline = deadline;
        preferred = new LinkedHashMap<>(hints);
    }

    static final class Result {
        final Ability play;
        final Map<UUID, List<UUID>> plan;
        final int value;
        Boolean answer;
        Integer amount;

        MadPlayer.Trial trial() {
            return new MadPlayer.Trial(play, answer, amount);
        }

        Result scored(int score) {
            Result result = new Result(play, plan, score);
            result.answer = answer;
            result.amount = amount;
            return result;
        }

        int depth;
        String line;
        List<Result> alternatives = Collections.emptyList();

        Result(Ability play, Map<UUID, List<UUID>> plan, int value) {
            this.play = play;
            this.plan = plan;
            this.value = value;
        }

        String key() {
            if (play == null) {
                return plan.toString();
            }
            // Each synthetic pass has a fresh mode UUID.
            if (play instanceof PassAbility) {
                return "pass";
            }
            StringBuilder key = new StringBuilder().append(play.getSourceId()).append('/').append(play)
                    .append(play.getModes().getSelectedModes()).append(play.getManaCostsToPay());
            for (Target target : play.getTargets()) {
                for (UUID id : target.getTargets()) {
                    key.append('/').append(id).append('=').append(target.getTargetAmount(id));
                }
            }
            if (answer != null || amount != null) {
                key.append('/').append(answer).append('/').append(amount);
            }
            return key.toString();
        }
    }

    private static final class Decision {
        final UUID actor;
        final boolean attack;
        final List<Ability> plays;

        Decision(UUID actor, boolean attack, List<Ability> plays) {
            this.actor = actor;
            this.attack = attack;
            this.plays = plays;
        }
    }

    Result best() {
        return published;
    }

    void search(Game initial, Boolean attack, int maxDepth) {
        Game game = prepare(initial);
        strategy = ((ComputerPlayer) game.getPlayer(perspective)).getStrategy();
        firstTurn = game.getTurnNum();
        game.getState().getDelayed().forEach(d -> originalDelayed.add(d.getId()));
        for (Permanent permanent : game.getBattlefield().getAllActivePermanents()) {
            if (permanent.isBattle(game)) {
                existingBattles.add(permanent.getId());
            }
        }
        if (strategy != null && strategy.turns > 1) {
            for (Player player : game.getPlayers().values()) {
                StrategicPlan.sampleHidden(perspective, player, game);
            }
        }
        checkDefense = !Boolean.FALSE.equals(attack) && game.getPlayers().size() == 2
                && perspective.equals(game.getActivePlayerId());
        // Use the same horizon for all declarations, even when one removes
        // the last source of a reply. Check legality only after the turn changes.
        compareMain = checkDefense && Boolean.TRUE.equals(attack)
                && game.getOpponents(perspective, true).stream().anyMatch(id ->
                game.getBattlefield().getAllActivePermanents(id).stream().anyMatch(p ->
                p.getAbilities(game).getActivatedAbilities(Zone.BATTLEFIELD).stream()
                        .anyMatch(a -> !a.isManaAbility())));
        // Compare the full reply when behind, too. A survival-only window cannot
        // distinguish stabilizing from taking a large but nonlethal loss.
        race = checkDefense && (compareMain || attack == null || evaluate(game, perspective) < 0
                || crowded(game) && game.getPlayers().values().stream().allMatch(p ->
                game.getBattlefield().getAllActivePermanents(p.getId()).stream()
                        .filter(c -> c.isCreature(game) && c.getPower().getValue() > 0).limit(3).count() == 3));
        // A pending trigger can be part of the winning line. Let the engine
        // resolve the stack and check blocks before spending another resource.
        PhaseStep step = game.getTurnStepType();
        boolean beforeDamage = attack == null && !step.isBefore(PhaseStep.PRECOMBAT_MAIN)
                && step.isBefore(PhaseStep.COMBAT_DAMAGE);
        if (checkDefense && (beforeDamage
                || Boolean.TRUE.equals(attack) && game.getStack().isEmpty() && crowded(game))) {
            Result finish = checkFinish(game, attack);
            if (finish != null) {
                publish(finish);
                return;
            }
        }
        List<Ability> plays = attack == null ? options(game, perspective) : null;
        if (plays != null) {
            plays.removeIf(play -> TemporaryCombatTrick.hold(game, play));
            deferEmptyPayments(game, plays);
        }
        if (plays != null && plays.size() == 1 && plays.get(0) instanceof PassAbility) {
            return;
        }
        if (attack != null && plans(game, perspective, attack).size() == 1) {
            return; // No creature can make a declaration.
        }
        Decision root = new Decision(perspective, Boolean.TRUE.equals(attack), plays);
        // A reply tree for pass alone can exhaust the window. Obtain a
        // comparable, settled fallback for each direct choice first.
        if (plays != null && checkDefense && game.getStack().isEmpty()
                && (game.getTurnStepType() == PhaseStep.PRECOMBAT_MAIN
                || game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN)) {
            throughDamage = false;
            expand(game, root, RESOLUTION_ONLY, Integer.MIN_VALUE, Integer.MAX_VALUE, true);
            hasFallback = published != null;
            rootPass = null;
            if (interrupted) {
                return;
            }
        }
        // A narrow choice between independent actions can afford one follow-up.
        // A large family of variants instead needs breadth before replies.
        int distinct = plays == null ? 0 : (int) plays.stream().map(Ability::getOriginalId).distinct().count();
        boolean setup = plays != null && checkDefense && maxDepth >= 2
                && distinct > 2 && distinct <= 6 && distinct == plays.size();
        boolean manyVariants = distinct > 0 && plays.size() >= 2 * distinct;
        // Depth counts voluntary actions, never passes or phase changes.
        for (int depth = 0; depth <= maxDepth && !exhausted(); depth++) {
            // Finish a bounded comparison before expanding the search on busy positions.
            iteration = depth;
            preview = depth == 0 && (crowded(game) || setup || manyVariants);
            // Compare immediate outcomes before spending the budget on replies.
            priorityPreview = preview && attack == null && checkDefense;
            previewContinuation = priorityPreview && setup;
            deeper = preview;
            if (ranking != null) {
                ranking.clear();
            }
            Result result = choose(game, root, depth, Integer.MIN_VALUE, Integer.MAX_VALUE, true);
            if (interrupted || result == null) {
                break;
            }
            publish(result);
            completedDepth = true;
            // Never overwrite a two-action preview with a shallower iteration.
            if (previewContinuation) {
                depth++;
            }
            if (!deeper) {
                break;
            }
        }
    }

    // Even a small board may already win without spending another resource.
    // Give the widest declaration a short, isolated engine search before
    // the breadth of setup actions consumes this window. Recheck at declaration.
    private Result checkFinish(Game game, Boolean attack) {
        long now = System.nanoTime();
        MadTurnSearch probe = new MadTurnSearch(perspective, 32,
                now + (deadline - now) / 4, true, Collections.emptyMap());
        probe.finishProbe = true;
        probe.firstTurn = firstTurn;
        probe.preview = true;
        List<Ability> pass = attack == null ? Collections.singletonList(new PassAbility()) : null;
        Result result = probe.expand(probe.copy(game), new Decision(perspective, attack != null, pass),
                0, Integer.MIN_VALUE, Integer.MAX_VALUE, false);
        return !probe.interrupted && result != null && result.value == GameStateEvaluator2.WIN_GAME_SCORE
                ? result : null;
    }

    private List<Ability> options(Game game, UUID actor) {
        List<Ability> plays = ((SimulatedPlayer2) game.getPlayer(actor)).simulatePriority(game);
        plays.removeIf(a -> !(a instanceof ActivatedAbility) || a instanceof StaticAbility);
        ComputerPlayer6.optimize(game, plays);
        SearchOrder.distinctFirst(plays, Ability::getOriginalId);
        UUID intended = ((ComputerPlayer) game.getPlayer(actor)).intendedCard();
        if (intended != null) {
            plays.sort(Comparator.comparingInt(a -> a instanceof PassAbility ? 0
                    : intended.equals(a.getSourceId()) ? 1 : 2));
        }
        return plays;
    }

    void request(Game game, UUID actor, boolean attack) {
        if (checkingTransition) {
            // No speculative declarations during a passive transition.
            if (timedOut()) {
                game.pause();
            }
            return;
        }
        pending = new Decision(actor, attack, null);
        game.pause();
    }

    // Buying another stack object can push a rival's last action beyond
    // the search horizon. Compare the actual resolution against passing
    // before crediting a repeatable payment with that apparent advantage.
    private void deferEmptyPayments(Game game, List<Ability> plays) {
        throughDamage = game.getTurnStepType() == PhaseStep.DECLARE_BLOCKERS
                || game.getTurnStepType() == PhaseStep.FIRST_COMBAT_DAMAGE;
        String baseline = null;
        for (Iterator<Ability> it = plays.iterator(); it.hasNext() && !timedOut();) {
            Ability play = it.next();
            if (!(play instanceof ActivatedAbilityImpl) || ((ActivatedAbilityImpl) play).getTiming() != TimingRule.INSTANT
                    || game.getPermanent(play.getSourceId()) == null || play.getManaCostsToPay().isEmpty()
                    || !play.getManaCostsToPay().getVariableCosts().isEmpty()
                    || !play.getCosts().isEmpty() || play.isModal() || !play.getTargets().isEmpty()) {
                continue;
            }
            if (baseline == null) {
                baseline = resolution(game, null);
                if (baseline == null) {
                    return;
                }
            }
            if (baseline.equals(resolution(game, play))) {
                it.remove();
            }
        }
    }

    private String resolution(Game game, Ability play) {
        Game sim = copy(game);
        sim.getState().resume();
        List<Permanent> paid = new ArrayList<>();
        if (play != null) {
            MadPlayer player = (MadPlayer) sim.getPlayer(perspective);
            if (!player.attempt(new Result(play, null, 0).trial(),
                    () -> ComputerPlayer6.perform(sim, player, play.copy()))) {
                return null;
            }
            for (Permanent p : sim.getBattlefield().getAllActivePermanents(perspective)) {
                Permanent old = game.getPermanent(p.getId());
                if (p.isTapped() && old != null && !old.isTapped()) {
                    paid.add(p);
                }
            }
            sim.getState().handleSimultaneousEvent(sim);
            sim.applyEffects();
        } else if (throughDamage || !game.getStack().isEmpty()) {
            sim.getPlayer(perspective).pass(sim);
        }
        if (!settle(sim) || sim.checkIfGameIsOver() || sim.getTotalErrorsCount() != game.getTotalErrorsCount()) {
            return null;
        }
        // Normalize only the payment and priority cursor on this disposable
        // copy. Preserve changes to the board, player zones and queued work.
        for (Permanent p : paid) {
            if (!p.isTapped()) {
                return null;
            }
            p.setTapped(false);
        }
        // Display hints appear as hidden abilities in the engine snapshot.
        // A tooltip change alone is not a reason to spend resources.
        for (Permanent permanent : sim.getBattlefield().getAllPermanents()) {
            permanent.getAbilities().removeIf(a -> !a.getRuleVisible() && !a.getHints().isEmpty());
        }
        sim.getState().setPriorityPlayerId(perspective);
        sim.getState().setPlayerByOrderId(perspective);
        return sim.getState().getValue(true) + "/" + sim.getState().getDelayed().size()
                + "/" + sim.getPlayer(perspective).getManaPool();
    }

    private boolean settle(Game sim) {
        if (!throughDamage && sim.getStack().isEmpty()) {
            return true;
        }
        resolving = true;
        resolved = false;
        priorities = 0;
        try {
            sim.getTurn().resumePlay(sim, true);
            return resolved || sim.checkIfGameIsOver();
        } finally {
            resolving = false;
        }
    }

    void priority(Game game, UUID actor) {
        if (checkingTransition) {
            if (timedOut() || ++priorities > 64
                    || (perspective.equals(game.getActivePlayerId())
                    && game.getTurnStepType() == PhaseStep.PRECOMBAT_MAIN)) {
                game.pause();
            } else {
                game.getPlayer(actor).pass(game);
            }
            return;
        }
        if (setupSource != null && !counterattack && game.getTurnNum() == firstTurn) {
            pendingSetup |= ResolutionAudit.pending(game, setupSource);
            usedSetup |= ResolutionAudit.triggered(game, setupSource);
        }
        if (resolving) {
            resolved = game.getStack().isEmpty()
                    && (!throughDamage || !game.getTurnStepType().isBefore(PhaseStep.END_COMBAT));
            if (resolved || timedOut() || ++priorities > 32) {
                game.pause();
            } else {
                game.getPlayer(actor).pass(game);
            }
            return;
        }
        if (strategy != null && !counterattack && game.getTurnNum() - firstTurn >= strategy.turns) {
            horizon = true;
            game.pause();
            return;
        }
        if (counterattack && !race && (game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN
                || game.getTurnStepType() == PhaseStep.END_TURN)) {
            combatFinished = true;
            game.pause();
            return;
        }
        if (++priorities > 256 || exhausted()) {
            interrupted = true;
            game.pause();
            return;
        }
        if (awaitingMain && game.getTurnStepType() == PhaseStep.PRECOMBAT_MAIN
                && actor.equals(game.getActivePlayerId()) && game.getStack().isEmpty()) {
            // One voluntary action per line. The nested search still resolves
            // costs, forced choices, triggers, and subsequent combat normally.
            awaitingMain = false;
            List<Ability> replies = options(game, actor);
            replies.removeIf(a -> !(a instanceof PassAbility) && game.getPermanent(a.getSourceId()) == null);
            if (replies.size() > 1) {
                replies.sort(Comparator.comparingInt(a -> a instanceof PassAbility ? 0 : 1));
                pending = new Decision(actor, false, replies.subList(0, Math.min(9, replies.size())));
                game.pause();
                return;
            }
        }
        if (reserveReply && depthLeft == 1 && perspective.equals(actor)) {
            game.getPlayer(actor).pass(game);
            return;
        }
        if (depthLeft <= 0) {
            if (!counterattack) {
                deeper = true;
            }
        } else {
            List<Ability> plays = options(game, actor);
            if (plays.size() > 1) {
                pending = new Decision(actor, false, plays);
                game.pause();
                return;
            }
        }
        game.getPlayer(actor).pass(game);
    }

    private Integer finish(Game game, int depth, int alpha, int beta) {
        pending = null;
        combatFinished = false;
        priorities = 0;
        depthLeft = depth;
        // Keep the passed flags. Only taking an action or resolving the stack
        // reopens priority for players who have already passed.
        int errors = game.getTotalErrorsCount();
        horizon = false;
        if (strategy != null && strategy.turns > 1 && !counterattack && iteration > 0) {
            // Use the engine's turn transition, including draws, extra turns and delayed effects.
            // Keep iteration zero as a complete current-turn fallback on timeout.
            game.pause();
            game.resume();
        } else {
            game.getTurn().resumePlay(game, true);
        }
        if (game.getTotalErrorsCount() != errors) {
            return null;
        }
        String note = strategy == null || ranking == null ? null
                : ((ComputerPlayer) game.getPlayer(perspective)).takeChoiceNote();
        Integer value;
        if (pending != null) {
            Result result = choose(game, pending, depth, alpha, beta, false);
            value = result == null ? null : result.value;
            continuation = result == null ? null : result.line;
        } else {
            value = scoreLeaf(game);
            continuation = null;
        }
        if (note != null) {
            continuation = note + (continuation == null ? "" : " -> " + continuation);
        }
        return value;
    }

    private static void advanceTurn(Game reply, UUID nextPlayer) {
        for (Player player : reply.getPlayers().values()) {
            player.endOfTurn(reply);
        }
        reply.getState().resetWatchers();
        reply.getState().cleanupPermanentCostsTags(reply);
        reply.getState().setTurnNum(reply.getTurnNum() + 1);
        reply.getState().setPlayerByOrderId(nextPlayer);
        reply.getState().setActivePlayerId(nextPlayer);
    }

    private boolean newPending(Game game) {
        return game.getState().getDelayed().stream().anyMatch(d -> !originalDelayed.contains(d.getId()));
    }

    // A newly scheduled event can change the outcome before another
    // voluntary play. Check terminal results only, never credit the draw.
    private boolean losesAtTransition(Game game) {
        Game reply = copy(game);
        if (reply.getState().getTurnMods().useNextExtraTurn() != null) {
            return false;
        }
        checkingTransition = true;
        int savedPriorities = priorities;
        priorities = 0;
        try {
            if (perspective.equals(game.getActivePlayerId())) {
                UUID opponent = game.getOpponents(perspective, true).stream().findFirst().orElse(null);
                if (opponent == null) {
                    return false;
                }
                advanceTurn(reply, opponent);
                reply.getTurn().play(reply, reply.getPlayer(opponent));
                if (reply.isPaused() || timedOut() || reply.checkIfGameIsOver()
                        || reply.getState().getTurnMods().useNextExtraTurn() != null) {
                    return false;
                }
            }
            advanceTurn(reply, perspective);
            reply.getTurn().play(reply, reply.getPlayer(perspective));
            return reply.getTotalErrorsCount() == game.getTotalErrorsCount()
                    && reply.getPlayer(perspective).hasLost();
        } finally {
            priorities = savedPriorities;
            checkingTransition = false;
        }
    }

    private Integer scoreLeaf(Game game) {
        if (game.isPaused() && !combatFinished && !horizon) {
            return null;
        }
        if (counterattack && !race && !game.checkIfGameIsOver()) {
            return 0; // any surviving defense refutes forced lethal
        }
        if (!counterattack && game.getTurnNum() == firstTurn && game.getPlayers().size() == 2
                && !game.getState().isExtraTurn()
                && !game.checkIfGameIsOver() && !exhausted() && newPending(game)
                && losesAtTransition(game)) {
            return GameStateEvaluator2.LOSE_GAME_SCORE;
        }
        int score = evaluate(game, perspective);
        if (strategy != null && !game.checkIfGameIsOver()) {
            score += strategy.potential(game, game.getPlayer(perspective));
            if (horizon) {
                return score;
            }
        }
        if (counterattack || priorityPreview || !checkDefense || game.checkIfGameIsOver() || exhausted()) {
            return score;
        }
        UUID opponent = game.getOpponents(perspective, true).stream().findFirst().orElse(null);
        if (opponent == null || game.getState().isExtraTurn()
                || !compareMain && game.getBattlefield().getAllActivePermanents(opponent).stream().noneMatch(p -> p.isCreature(game))) {
            return score;
        }

        // The reply starts on a private copy of this declaration's outcome.
        Game reply = copy(game);
        if (reply.getState().getTurnMods().useNextExtraTurn() != null) {
            return score;
        }
        advanceTurn(reply, opponent);
        pending = null;
        priorities = 0;
        depthLeft = 0;
        counterattack = true;
        try {
            awaitingMain = compareMain;
            // The engine handles untap, attack restrictions, damage and triggers.
            if (reply.getTurn().play(reply, reply.getPlayer(opponent))) {
                return score;
            }
            Integer value;
            if (pending != null) {
                Result result = choose(reply, pending, 0, GameStateEvaluator2.LOSE_GAME_SCORE,
                        race ? GameStateEvaluator2.WIN_GAME_SCORE : GameStateEvaluator2.LOSE_GAME_SCORE + 1, false);
                value = result == null ? null : result.value;
            } else {
                value = scoreLeaf(reply);
            }
            // Only the full window distinguishes surviving lines.
            if (value == null) {
                return score;
            }
            if (value == GameStateEvaluator2.LOSE_GAME_SCORE) {
                return value;
            }
            if (race) {
                // Discount the less certain second turn. A projected win
                // should never outrank winning right now.
                return score + (value - score) / 2;
            }
            return score;
        } finally {
            awaitingMain = false;
            counterattack = false;
            combatFinished = false;
        }
    }

    private String position(Game game, Decision decision) {
        StringBuilder key = new StringBuilder(game.getState().getValue(true, game));
        key.append(game.getTurnNum()).append("/").append(game.getState().getStepNum());
        for (Permanent permanent : game.getBattlefield().getAllPermanents()) {
            key.append(permanent.getId()).append(permanent.hasSummoningSickness());
        }
        key.append(decision.actor).append(decision.plays == null ? decision.attack ? "attack" : "block" : "priority");
        for (Player player : game.getPlayers().values()) {
            key.append(player.getManaPool()).append('/').append(player.getLandsPlayed());
        }
        return key.toString();
    }

    private Result choose(Game game, Decision decision, int depth, int alpha, int beta, boolean root) {
        if (decision.plays == null || counterattack || depth == 0 || !decision.actor.equals(perspective)) {
            return expand(game, decision, depth, alpha, beta, root);
        }
        // A simulated continuation can become a later live priority window.
        // Include the freshly generated choices, modes, targets and mana.
        StringBuilder signature = new StringBuilder(position(game, decision)).append('/').append(depth);
        for (Ability play : decision.plays) {
            signature.append('|').append(new Result(play, null, 0).key());
        }
        String key = signature.toString();
        Integer estimate = estimates.get(key);
        Result result = null;
        if (estimate != null && estimate > alpha && estimate < beta) {
            scoreHits++;
            // Aspiration search. Failures are bounds, never decisions. Restore
            // the pass comparison before retrying with the original window.
            int low = Math.max(alpha, estimate - 150);
            int high = Math.min(beta, estimate + 150);
            Integer savedPass = rootPass;
            result = expand(game, decision, depth, low, high, root);
            if (interrupted) {
                return null;
            }
            if (result == null || result.value <= low || result.value >= high) {
                rootPass = savedPass;
                result = null;
            }
        }
        if (result == null) {
            result = expand(game, decision, depth, alpha, beta, root);
        }
        if (result != null && !interrupted && result.value > alpha && result.value < beta) {
            completed.put(key, result.value);
        }
        return result;
    }

    private Result expand(Game game, Decision decision, int depth, int alpha, int beta, boolean root) {
        if (exhausted()) {
            interrupted = true;
            return null;
        }
        UUID actor = decision.actor;
        boolean maximize = actor.equals(perspective);
        List<Result> moves = new ArrayList<>();
        if (decision.plays == null) {
            List<Map<UUID, List<UUID>>> declarations = plans(game, actor, decision.attack);
            if (finishProbe && decision.attack) {
                declarations = Collections.singletonList(Collections.max(declarations, Comparator.comparingInt(Map::size)));
            }
            for (Map<UUID, List<UUID>> plan : declarations) {
                moves.add(new Result(null, plan, 0));
            }
        } else {
            for (Ability play : decision.plays) {
                moves.add(new Result(play, null, 0));
            }
        }
        String position = position(game, decision);
        if (!path.add(position)) {
            // The same player reached the same decision without progress.
            // Stop the cycle by passing, not by scoring the unresolved stack.
            if (decision.plays == null) {
                return null;
            }
            Game sim = copy(game);
            sim.getState().resume();
            sim.getPlayer(actor).pass(sim);
            Integer value = finish(sim, depth, alpha, beta);
            return value == null ? null : new Result(new PassAbility(), null, value);
        }
        String hint = preferred.get(position);
        // Keep root priority ties in the original order. A shallow winner
        // may tie a more flexible first action once continuations are explored.
        if (hint != null && (!root || decision.plays == null)) {
            for (int i = 0; i < moves.size(); i++) {
                if (hint.equals(moves.get(i).key())) {
                    moves.add(0, moves.remove(i));
                    break;
                }
            }
        }
        Integer previousPass = rootPass;
        Result best = null;
        for (int index = 0; index < moves.size(); index++) {
            Result move = moves.get(index);
            if (exhausted() || interrupted) {
                interrupted = true;
                break;
            }
            remaining--;
            Game sim = copy(game);
            sim.getState().resume();
            int nextDepth = depth;
            ResolutionAudit audit = depth == RESOLUTION_ONLY && move.play instanceof mage.abilities.SpellAbility
                    ? ((ComputerPlayer) sim.getPlayer(actor)).observeResolution(move.play.getSourceId()) : null;
            if (move.play == null) {
                if (!apply(sim, actor, decision.attack, move.plan) || !legal(sim, actor, decision.attack)) {
                    continue;
                }
            } else if (move.play instanceof PassAbility) {
                sim.getPlayer(actor).pass(sim);
            } else {
                MadPlayer player = (MadPlayer) sim.getPlayer(actor);
                MadPlayer.Trial trial = move.trial();
                boolean played = player.attempt(trial, () -> ComputerPlayer6.perform(sim, player, move.play.copy()));
                // Branch on the first optional choice. Repeated prompts retain
                // their ordinary defaults so a repeatable choice cannot loop.
                if (move.answer == null && trial.usedAnswer != null) {
                    Result other = new Result(move.play, null, 0);
                    other.answer = !trial.usedAnswer;
                    moves.add(index + 1, other);
                }
                move.answer = trial.usedAnswer;
                move.amount = trial.usedAmount;
                if (!played) {
                    // The initial estimate can exceed the feasible amount. Let
                    // the engine validate a smaller bid on a fresh copy.
                    if (move.amount != null && move.amount > trial.minimum) {
                        Result smaller = move.scored(0);
                        smaller.amount = trial.minimum + (move.amount - trial.minimum) / 2;
                        moves.add(index + 1, smaller);
                    }
                    continue;
                }
                sim.getState().handleSimultaneousEvent(sim);
                sim.applyEffects();
                nextDepth = Math.max(0, depth - 1);
                // A short first pass can compare setup moves before the full
                // reply search. Limit the extension to narrow choice lists.
                if (root && previewContinuation) {
                    nextDepth = 1;
                }
            }
            // A fail-low bound equal to the incumbent is insufficient to
            // replace it on a tie. Search one point below it at the root.
            int lower = root && alpha > Integer.MIN_VALUE ? alpha - 1 : alpha;
            Integer value;
            if (depth == RESOLUTION_ONLY) {
                if (!settle(sim) || sim.getTotalErrorsCount() != game.getTotalErrorsCount()) {
                    continue;
                }
                if (audit != null && audit.wasted(game, sim, actor)) {
                    wasted.add(move.key());
                    continue;
                }
                // This short comparison stops before a follow-up is possible.
                // Leave expiring work to the continuation search, even when
                // the immediate score is inflated by incidental changes.
                if (audit != null && move.play.getTargets().isEmpty()
                        && ResolutionAudit.pending(sim, audit.source) && !sim.checkIfGameIsOver()) {
                    continue;
                }
                // A selection may look profitable before its delayed cost
                // resolves. Leave it to the continuation search, which can
                // verify the outcome through the next own upkeep.
                if (!(move.play instanceof PassAbility) && !sim.checkIfGameIsOver() && newPending(sim)) {
                    continue;
                }
                value = evaluate(sim, actor);
                if (!(move.play instanceof PassAbility) && !sim.checkIfGameIsOver()
                        && (game.getPermanent(move.play.getSourceId()) != null
                        || spentTarget(game, sim, move.play)
                        || game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN)) {
                    // Do not credit temporary improvements to an activation
                    // until a continuation demonstrates a use. Expire both
                    // positions so unrelated changes cancel.
                    Game baseline = copy(game);
                    int before = evaluate(baseline, actor);
                    baseline.getState().removeEotEffects(baseline);
                    sim.getState().removeEotEffects(sim);
                    value = Math.min(value, before + evaluate(sim, actor) - evaluate(baseline, actor));
                }
            } else {
                if (root && !wasted.isEmpty() && wasted.contains(move.key())) {
                    continue;
                }
                // Observe the continuation actually explored, including
                // responses on other players' turns. Do not credit a setup
                // merely for consuming an action in the reply search.
                boolean observe = root && move.play instanceof mage.abilities.SpellAbility
                        && move.play.getTargets().isEmpty();
                if (observe) {
                    setupSource = move.play.getSourceId();
                    pendingSetup = usedSetup = false;
                }
                // If a reply made passing worse than the passive baseline,
                // compare the activation at equal depth. Reserve the final
                // action for a reply so repeated payments cannot hide it.
                boolean savedReply = reserveReply;
                if (root && depth > 0 && passiveScore != null && rootPass != null
                        && rootPass < passiveScore && move.play != null && !(move.play instanceof PassAbility)
                        && game.getPermanent(move.play.getSourceId()) != null) {
                    nextDepth = depth;
                    reserveReply = true;
                }
                try {
                    value = finish(sim, nextDepth, lower, beta);
                } finally {
                    reserveReply = savedReply;
                    if (observe) {
                        setupSource = null;
                    }
                }
                if (observe && pendingSetup && !usedSetup && value != null
                        && value != GameStateEvaluator2.WIN_GAME_SCORE) {
                    continue;
                }
            }
            if (value == null || interrupted) {
                continue;
            }
            if (root && move.play != null && Math.abs(value) < GameStateEvaluator2.WIN_GAME_SCORE
                    && prematurePump(game, move.play)) {
                // Spending an instant before seeing blocks exposes it to
                // removal. Require more than three points of chip damage.
                value -= 1600;
            }
            boolean winning = value == (maximize ? GameStateEvaluator2.WIN_GAME_SCORE : GameStateEvaluator2.LOSE_GAME_SCORE);
            if (root && move.play instanceof PassAbility) {
                rootPass = value;
                if (depth == 0 && !previewContinuation) {
                    passiveScore = value;
                }
            }
            // A deeper pass may postpone the same sequence until later.
            // Compare with passing on the same remaining action budget
            // (one less), or retain an already proven first move.
            boolean main = game.getTurnStepType() == PhaseStep.PRECOMBAT_MAIN
                    || game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN;
            boolean provenPlay = root && completedDepth && (main || winning)
                    && value != GameStateEvaluator2.LOSE_GAME_SCORE
                    && move.play != null && best != null && best.play instanceof PassAbility
                    && ((previousPass != null && value > previousPass)
                    || (published != null && published.value <= value && move.key().equals(published.key())));
            if (root && ranking != null) {
                ranking.add(move.scored(value));
            }
            if (best == null || (maximize ? value > best.value : value < best.value)
                    || (value == best.value && (provenPlay || move.play instanceof PassAbility))) {
                best = move.scored(value);
                if (strategy != null && ranking != null) {
                    best.line = continuation;
                    if (!root && maximize && move.play != null && !(move.play instanceof PassAbility)) {
                        best.line = AiAnalysis.name(game, move.play.getSourceId())
                                + (continuation == null ? "" : " -> " + continuation);
                    }
                }
            }
            if (root && !completedDepth && !hasFallback) {
                publish(best);
            }
            if (maximize) {
                alpha = Math.max(alpha, value);
            } else {
                beta = Math.min(beta, value);
            }
            if (alpha >= beta || (winning && !(move.play instanceof PassAbility))) {
                break;
            }
        }
        if (best != null && !interrupted) {
            preferred.remove(position);
            preferred.put(position, best.key());
        }
        path.remove(position);
        return best;
    }

    static boolean prematurePump(Game game, Ability play) {
        if (!game.getStack().isEmpty() || !(play instanceof ActivatedAbilityImpl)
                || ((ActivatedAbilityImpl) play).getTiming() != TimingRule.INSTANT
                || play.getEffects().isEmpty()) {
            return false;
        }
        switch (game.getTurnStepType()) {
            case UPKEEP:
            case DRAW:
            case PRECOMBAT_MAIN:
            case BEGIN_COMBAT:
            case DECLARE_ATTACKERS:
                break;
            default:
                return false;
        }
        for (Effect effect : play.getEffects()) {
            if (!(effect instanceof BoostSourceEffect || effect instanceof BoostTargetEffect)
                    || ((ContinuousEffect) effect).getDuration() != Duration.EndOfTurn
                    || !effect.getOutcome().isGood()) {
                return false;
            }
        }
        return true;
    }

    private static boolean spentTarget(Game before, Game after, Ability action) {
        for (UUID id : AiAnalysis.targets(action)) {
            Permanent old = before.getPermanent(id);
            Permanent now = after.getPermanent(id);
            if (old != null && now != null && !old.isTapped() && now.isTapped()
                    && old.getControllerId().equals(action.getControllerId())) {
                return true;
            }
        }
        return false;
    }

    private int evaluate(Game game, UUID player) {
        int score = GameStateEvaluator2.evaluate(player, game, false).getTotalScore();
        if (game.checkIfGameIsOver()) {
            return score;
        }
        // Preserve board presence when both players are healthy. At low life
        // the evaluator's steep survival curve takes precedence.
        for (Player current : game.getPlayers().values()) {
            int reserve = Math.max(0, Math.min(20, current.getLife()) - 10);
            // Preserve future options. Only look at our own cards. Count
            // available sources, not floating mana that expires at cleanup.
            int cards = current.getHand().size();
            // The first two cards restore options. With a stocked hand,
            // the marginal value drops, especially for life-paid draws.
            int adjustment = -100 * reserve + 65 * cards + 40 * Math.min(2, cards);
            // Give bounded credit for selection, below the value of a
            // whole extra card. Do not stack credits for repeated choices.
            if (current.getId().equals(player) && current instanceof SimulatedPlayer2
                    && ((SimulatedPlayer2) current).hasSelectedDraw(game)) {
                adjustment += 45;
            }
            int available = 0;
            for (Permanent permanent : game.getBattlefield().getAllActivePermanents(current.getId())) {
                // Two damage to a healthy player is worth 200. Prefer reducing an
                // opposing walker's options, then progressing our own battle.
                if (permanent.isPlaneswalker(game) && !current.getId().equals(player)) {
                    adjustment += 150 * Math.min(8, permanent.getCounters(game).getCount(CounterType.LOYALTY));
                }
                // Score remaining defense so defeating a battle retains the credit
                // for progress. Do not penalize casting a new battle in this line.
                if (permanent.isBattle(game) && existingBattles.contains(permanent.getId())
                        && permanent.getProtectorId() != null && !current.getId().equals(permanent.getProtectorId())) {
                    adjustment -= 125 * Math.min(8, permanent.getCounters(game).getCount(CounterType.DEFENSE));
                }
                if (permanent.isTapped()) {
                    adjustment += permanent.isCreature(game) ? -80 : ArtificialScoringSystem.getTappedScore(game, permanent);
                } else if (available < 3 && (!permanent.isCreature(game) || !permanent.hasSummoningSickness())
                        && !permanent.getAbilities(game).getActivatedManaAbilities(Zone.BATTLEFIELD).isEmpty()) {
                    available++;
                }
            }
            adjustment += 6 * available;
            if (current.getId().equals(player)) {
                for (Card card : current.getHand().getCards(game)) {
                    if (card.isInstant(game) && card.getManaCost().manaValue() <= available) {
                        adjustment += 10;
                        break;
                    }
                }
            }
            score += current.getId().equals(player) ? adjustment : -adjustment;
        }
        return score;
    }

    private boolean exhausted() {
        return remaining <= 0 || timedOut();
    }

    private boolean timedOut() {
        return Thread.currentThread().isInterrupted() || System.nanoTime() - deadline >= 0;
    }

    private Game copy(Game game) {
        Game sim = game.createSimulationForAI();
        sim.setGameOptions(game.getOptions().copy());
        sim.setCustomData(this);
        return sim;
    }

    private Game prepare(Game sim) {
        sim.getOptions().stopOnTurn = null;
        sim.setCustomData(this);
        for (Player player : sim.getPlayers().values()) {
            if (!(player instanceof SimulatedPlayer2)) {
                sim.getState().getPlayers().put(player.getId(), new SimulatedPlayer2(player, perspective.equals(player.getId())));
            }
        }
        return sim;
    }

    private static boolean legal(Game game, UUID actor, boolean attack) {
        Player player = game.getPlayer(actor);
        if (!attack) {
            return game.getCombat().checkBlockRestrictions(player, game)
                    && game.getCombat().checkBlockRequirementsAfter(player, player, game)
                    && game.getCombat().checkBlockRestrictionsAfter(player, player, game);
        }
        Set<UUID> attackers = game.getCombat().getAttackers();
        for (UUID id : attackers) {
            Permanent creature = game.getPermanent(id);
            for (Map.Entry<RestrictionEffect, Set<Ability>> entry :
                    game.getContinuousEffects().getApplicableRestrictionEffects(creature, game).entrySet()) {
                for (Ability source : entry.getValue()) {
                    if (!entry.getKey().canAttackCheckAfter(attackers.size(), source, game, true)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    static boolean apply(Game game, UUID actor, boolean attack, Map<UUID, List<UUID>> plan) {
        Player player = game.getPlayer(actor);
        for (Map.Entry<UUID, List<UUID>> assignment : plan.entrySet()) {
            UUID creature = assignment.getKey();
            for (UUID target : assignment.getValue()) {
                if (attack) {
                    player.declareAttacker(creature, target, game, false);
                    if (!target.equals(game.getCombat().getDefenderId(creature))) {
                        return false;
                    }
                } else {
                    player.declareBlocker(actor, creature, target, game, false);
                    if (!game.getCombat().findGroup(target).getBlockers().contains(creature)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private List<Map<UUID, List<UUID>>> plans(Game game, UUID actor, boolean attack) {
        Player player = game.getPlayer(actor);
        Map<UUID, List<UUID>> options = new LinkedHashMap<>();
        if (attack) {
            for (UUID defender : game.getCombat().getDefenders()) {
                for (Permanent creature : player.getAvailableAttackers(defender, game)) {
                    if (!creature.isAttacking()) {
                        options.computeIfAbsent(creature.getId(), id -> new ArrayList<>()).add(defender);
                    }
                }
            }
        } else {
            for (Permanent blocker : player.getAvailableBlockers(game)) {
                for (CombatGroup group : game.getCombat().getGroups()) {
                    if (actor.equals(group.getDefendingPlayerId()) && !group.getAttackers().isEmpty()
                            && !group.getBlockers().contains(blocker.getId()) && group.canBlock(blocker, game)) {
                        options.computeIfAbsent(blocker.getId(), id -> new ArrayList<>()).add(group.getAttackers().get(0));
                    }
                }
            }
        }

        if (options.isEmpty()) {
            return Collections.singletonList(Collections.emptyMap());
        }
        // Expand each edge once. Different orders of the same set of blocks
        // are equivalent. Keep hold and full deployment even on wide boards.
        List<Map<UUID, List<UUID>>> plans = new ArrayList<>();
        plans.add(Collections.emptyMap());
        Map<UUID, List<UUID>> full = new LinkedHashMap<>();
        for (Map.Entry<UUID, List<UUID>> entry : options.entrySet()) {
            UUID id = entry.getKey();
            Permanent creature = game.getPermanent(id);
            List<UUID> targets = entry.getValue();
            int limit = attack ? 1 : creature.getMaxBlocks() == 0 ? targets.size()
                    : creature.getMaxBlocks() - creature.getBlocking();
            if (limit <= 0) {
                continue;
            }
            List<UUID> spread = new ArrayList<>();
            for (int i = 0; i < Math.min(limit, targets.size()); i++) {
                spread.add(targets.get((full.size() + i) % targets.size()));
            }
            full.put(id, spread);
            for (UUID target : targets) {
                if (plans.size() >= width - 1) {
                    break;
                }
                int count = plans.size();
                for (int i = 0; i < count && plans.size() < width - 1; i++) {
                    Map<UUID, List<UUID>> old = plans.get(i);
                    List<UUID> assigned = old.getOrDefault(id, Collections.emptyList());
                    if (assigned.size() < limit) {
                        Map<UUID, List<UUID>> next = new LinkedHashMap<>(old);
                        List<UUID> updated = new ArrayList<>(assigned);
                        updated.add(target);
                        next.put(id, updated);
                        plans.add(next);
                    }
                }
            }
        }
        if (!full.isEmpty()) {
            plans.remove(full);
            if (attack || plans.size() >= width - 1) {
                plans.add(1, full);
            } else {
                plans.add(full);
            }
        }
        if (!attack && plans.size() < width) {
            // Resolve equal outcomes with the fewest, smallest blockers. On
            // wide boards try the full defense early before the budget expires.
            plans.sort(Comparator.comparingInt((Map<UUID, List<UUID>> plan) -> plan.size())
                    .thenComparingInt(plan -> plan.keySet().stream()
                            .mapToInt(id -> game.getPermanent(id).getPower().getValue()).sum()));
        }
        // A lone attacker needs no coverage planning. Preserve the smallest
        // surviving blocker as the tie-breaker when every plan fits.
        if ((attack || plans.size() >= width || game.getCombat().getAttackers().size() > 1)
                && crowded(game)) {
            return prioritize(game, actor, attack, options, plans, full);
        }
        return plans;
    }

    private static boolean crowded(Game game) {
        int creatures = 0;
        for (Permanent permanent : game.getBattlefield().getAllActivePermanents()) {
            if (permanent.isCreature(game) && ++creatures >= 6) {
                return true;
            }
        }
        return false;
    }

    private List<Map<UUID, List<UUID>>> prioritize(Game game, UUID actor, boolean attack,
            Map<UUID, List<UUID>> options, List<Map<UUID, List<UUID>>> plans,
            Map<UUID, List<UUID>> full) {
        // Seed the bounded search from the entire board, including creatures
        // beyond the enumeration cutoff. These are ordering heuristics only.
        Set<Map<UUID, List<UUID>>> ordered = new LinkedHashSet<>();
        if (attack) {
            if (!counterattack) {
                ordered.add(Collections.emptyMap());
            }
            List<UUID> threats = new ArrayList<>(options.keySet());
            threats.sort(Comparator.comparingInt((UUID id) -> game.getPermanent(id).getPower().getValue()).reversed());
            for (UUID defender : game.getCombat().getDefenders()) {
                Player defending = game.getPlayer(defender);
                if (defending == null) {
                    continue;
                }
                List<Permanent> blockers = defending.getAvailableBlockers(game);
                Map<UUID, List<UUID>> evasive = new LinkedHashMap<>();
                Map<UUID, List<UUID>> favorable = new LinkedHashMap<>();
                Map<UUID, List<UUID>> team = new LinkedHashMap<>();
                for (UUID id : threats) {
                    if (!options.get(id).contains(defender)) {
                        continue;
                    }
                    Permanent attacker = game.getPermanent(id);
                    int count = 0;
                    int strongest = 0;
                    for (Permanent blocker : blockers) {
                        if (blocker.canBlock(id, game)) {
                            count++;
                            strongest = Math.max(strongest, blocker.getPower().getValue());
                        }
                    }
                    List<UUID> target = Collections.singletonList(defender);
                    team.put(id, target);
                    if (count < Math.max(1, attacker.getMinBlockedBy())) {
                        evasive.put(id, target);
                        favorable.put(id, target);
                    } else if (strongest < attacker.getToughness().getValue() - attacker.getDamage()) {
                        favorable.put(id, target);
                    }
                }
                if (counterattack) {
                    ordered.add(team);
                }
                ordered.add(evasive);
                ordered.add(favorable);
                ordered.add(team);
                if (!counterattack && !team.isEmpty()) {
                    // Leave a blocker for threats that few of our creatures
                    // can answer, even if that means holding our best attacker.
                    Map<UUID, List<UUID>> guarded = new LinkedHashMap<>(team);
                    for (Permanent threat : game.getBattlefield().getAllActivePermanents(defender)) {
                        if (!threat.isCreature(game) || threat.getPower().getValue() <= 0) {
                            continue;
                        }
                        UUID answer = null;
                        for (UUID id : team.keySet()) {
                            if (game.getPermanent(id).canBlock(threat.getId(), game)) {
                                if (answer != null) {
                                    answer = null;
                                    break;
                                }
                                answer = id;
                            }
                        }
                        if (answer != null) {
                            guarded.remove(answer);
                        }
                    }
                    ordered.add(guarded);
                }
                Map<UUID, List<UUID>> pressure = new LinkedHashMap<>();
                for (UUID id : team.keySet()) {
                    pressure.put(id, team.get(id));
                    ordered.add(new LinkedHashMap<>(pressure));
                    if (ordered.size() >= width / 2) {
                        break;
                    }
                }
            }
            ordered.add(full);
            ordered.add(Collections.emptyMap());
        } else {
            ordered.add(defense(game, options, false));
            ordered.add(defense(game, options, true));
            ordered.add(full);
            ordered.add(Collections.emptyMap());
        }
        ordered.addAll(plans);
        int limit = width;
        if (counterattack) {
            limit = attack ? 4 : 8;
        } else if (preview) {
            limit = priorityPreview ? 4 : (attack ? 12 : 8);
        }
        List<Map<UUID, List<UUID>>> result = new ArrayList<>(ordered);
        return result.subList(0, Math.min(limit, result.size()));
    }

    private static Map<UUID, List<UUID>> defense(Game game, Map<UUID, List<UUID>> options, boolean trade) {
        Map<UUID, List<UUID>> plan = new LinkedHashMap<>();
        Map<UUID, List<UUID>> candidates = new LinkedHashMap<>();
        options.forEach((blocker, attackers) -> attackers.forEach(attacker ->
                candidates.computeIfAbsent(attacker, id -> new ArrayList<>()).add(blocker)));
        List<UUID> threats = new ArrayList<>(candidates.keySet());
        threats.sort(Comparator.comparingInt((UUID id) -> game.getPermanent(id).getPower().getValue())
                .reversed().thenComparingInt(id -> candidates.get(id).size()));
        for (UUID id : threats) {
            Permanent attacker = game.getPermanent(id);
            int power = attacker.getPower().getValue();
            int toughness = attacker.getToughness().getValue() - attacker.getDamage();
            List<UUID> available = candidates.get(id);
            available.removeIf(plan::containsKey);
            available.sort(Comparator.comparingInt((UUID blocker) -> {
                Permanent creature = game.getPermanent(blocker);
                boolean survives = creature.getToughness().getValue() - creature.getDamage() > power;
                boolean kills = creature.getPower().getValue() >= toughness;
                return (survives ? 0 : 2) + (kills ? 0 : 1);
            }).thenComparingInt(b -> options.get(b).size())
                    .thenComparingInt(b -> game.getPermanent(b).getPower().getValue()));
            int needed = Math.max(1, attacker.getMinBlockedBy());
            if (available.size() < needed) {
                continue;
            }
            if (trade) {
                int total = 0;
                int count = 0;
                for (UUID blocker : available) {
                    total += game.getPermanent(blocker).getPower().getValue();
                    count++;
                    if (count >= needed && total >= toughness) {
                        break;
                    }
                }
                if (total >= toughness && (attacker.getMaxBlockedBy() == 0 || count <= attacker.getMaxBlockedBy())) {
                    needed = count;
                } else {
                    Permanent first = game.getPermanent(available.get(0));
                    if (first.getToughness().getValue() - first.getDamage() <= power) {
                        continue; // also examine declining an unfavorable trade
                    }
                }
            }
            for (int i = 0; i < needed; i++) {
                plan.put(available.get(i), Collections.singletonList(id));
            }
        }
        return plan;
    }
}
