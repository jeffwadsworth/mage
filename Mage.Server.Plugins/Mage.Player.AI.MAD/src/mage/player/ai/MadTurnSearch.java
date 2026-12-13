package mage.player.ai;

import mage.abilities.Ability;
import mage.abilities.ActivatedAbility;
import mage.abilities.SpellAbility;
import mage.abilities.StaticAbility;
import mage.abilities.common.PassAbility;
import mage.constants.PhaseStep;
import mage.constants.Zone;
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
    private int depthLeft;
    private int priorities;
    private Decision pending;
    private boolean deeper;
    private boolean interrupted;
    private boolean completedDepth;
    private final Set<String> path = new HashSet<>();
    private volatile Result published;
    // State summaries omit some card-specific history. Cache ordering hints
    // only, never reuse scores or abilities from another game instance.
    private final Map<String, String> preferred;
    private boolean checkDefense;
    private boolean counterattack;
    private boolean combatFinished;

    void saveHints(Map<String, String> hints) {
        // Keep recent principal moves only. Never copy a simulated ability,
        // a minimax value, or a reference to the game into the next search.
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

        Result(Ability play, Map<UUID, List<UUID>> plan, int value) {
            this.play = play;
            this.plan = plan;
            this.value = value;
        }

        String key() {
            if (play == null) {
                return plan.toString();
            }
            StringBuilder key = new StringBuilder().append(play.getSourceId()).append('/').append(play)
                    .append(play.getModes().getSelectedModes()).append(play.getManaCostsToPay());
            for (Target target : play.getTargets()) {
                for (UUID id : target.getTargets()) {
                    key.append('/').append(id).append('=').append(target.getTargetAmount(id));
                }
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
        checkDefense = Boolean.TRUE.equals(attack) && game.getPlayers().size() == 2
                && perspective.equals(game.getActivePlayerId());
        List<Ability> plays = attack == null ? options(game, perspective) : null;
        if (plays != null && plays.size() == 1 && plays.get(0) instanceof PassAbility) {
            return;
        }
        if (attack != null && plans(game, perspective, attack).size() == 1) {
            return; // No creature can make a declaration.
        }
        Decision root = new Decision(perspective, Boolean.TRUE.equals(attack), plays);
        // Depth counts voluntary actions, never passes or phase changes.
        for (int depth = 0; depth <= maxDepth && !exhausted(); depth++) {
            deeper = false;
            Result result = choose(game, root, depth, Integer.MIN_VALUE, Integer.MAX_VALUE, true);
            if (interrupted || result == null) {
                break;
            }
            published = result;
            completedDepth = true;
            if (!deeper) {
                break;
            }
        }
    }

    private List<Ability> options(Game game, UUID actor) {
        List<Ability> plays = ((SimulatedPlayer2) game.getPlayer(actor)).simulatePriority(game);
        plays.removeIf(a -> !(a instanceof ActivatedAbility) || a instanceof StaticAbility);
        ComputerPlayer6.optimize(game, plays);
        return plays;
    }

    void request(Game game, UUID actor, boolean attack) {
        pending = new Decision(actor, attack, null);
        game.pause();
    }

    void priority(Game game, UUID actor) {
        if (counterattack && (game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN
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
        game.getTurn().resumePlay(game, true);
        if (game.getTotalErrorsCount() != errors) {
            return null;
        }
        if (pending != null) {
            Result result = choose(game, pending, depth, alpha, beta, false);
            return result == null ? null : result.value;
        }
        return scoreLeaf(game);
    }

    private Integer scoreLeaf(Game game) {
        if (game.isPaused() && !combatFinished) {
            return null;
        }
        int score = evaluate(game, perspective);
        if (counterattack || !checkDefense || game.checkIfGameIsOver() || exhausted()) {
            return score;
        }
        UUID opponent = game.getOpponents(perspective, true).stream().findFirst().orElse(null);
        if (opponent == null || game.getState().isExtraTurn()
                || game.getBattlefield().getAllActivePermanents(opponent).stream().noneMatch(p -> p.isCreature(game))) {
            return score;
        }

        // Keep the current-turn evaluation unless the opponent can force
        // a terminal result. Do not reward simulated draws or hidden cards.
        Game reply = copy(game);
        if (reply.getState().getTurnMods().useNextExtraTurn() != null) {
            return score;
        }
        for (Player player : reply.getPlayers().values()) {
            player.endOfTurn(reply);
        }
        reply.getState().resetWatchers();
        reply.getState().cleanupPermanentCostsTags(reply);
        reply.getState().setTurnNum(reply.getTurnNum() + 1);
        reply.getState().setPlayerByOrderId(opponent);
        reply.getState().setActivePlayerId(opponent);
        pending = null;
        priorities = 0;
        depthLeft = 0;
        counterattack = true;
        try {
            // Search public combat declarations, passing optional priority.
            // The engine handles untap, attack restrictions, damage and triggers.
            if (reply.getTurn().play(reply, reply.getPlayer(opponent))) {
                return score;
            }
            Integer value;
            if (pending != null) {
                Result result = choose(reply, pending, 0, Integer.MIN_VALUE, Integer.MAX_VALUE, false);
                value = result == null ? null : result.value;
            } else {
                value = scoreLeaf(reply);
            }
            if (value != null && (value == GameStateEvaluator2.LOSE_GAME_SCORE
                    || value == GameStateEvaluator2.WIN_GAME_SCORE)) {
                return value;
            }
            return score;
        } finally {
            counterattack = false;
            combatFinished = false;
        }
    }

    private String position(Game game, Decision decision) {
        StringBuilder key = new StringBuilder(game.getState().getValue(true, game));
        key.append(game.getState().getStepNum());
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
        if (exhausted()) {
            interrupted = true;
            return null;
        }
        UUID actor = decision.actor;
        boolean maximize = actor.equals(perspective);
        List<Result> moves = new ArrayList<>();
        if (decision.plays == null) {
            for (Map<UUID, List<UUID>> plan : plans(game, actor, decision.attack)) {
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
        if (hint != null) {
            for (int i = 0; i < moves.size(); i++) {
                if (hint.equals(moves.get(i).key())) {
                    moves.add(0, moves.remove(i));
                    break;
                }
            }
        }
        Result best = null;
        for (Result move : moves) {
            if (exhausted() || interrupted) {
                interrupted = true;
                break;
            }
            remaining--;
            Game sim = copy(game);
            sim.getState().resume();
            int nextDepth = depth;
            if (move.play == null) {
                if (!apply(sim, actor, decision.attack, move.plan) || !legal(sim, actor, decision.attack)) {
                    continue;
                }
            } else if (move.play instanceof PassAbility) {
                sim.getPlayer(actor).pass(sim);
            } else {
                if (!ComputerPlayer6.perform(sim, sim.getPlayer(actor), move.play.copy())) {
                    continue;
                }
                sim.getState().handleSimultaneousEvent(sim);
                sim.applyEffects();
                nextDepth = Math.max(0, depth - 1);
            }
            // A fail-low bound equal to the incumbent is insufficient to
            // replace it on a tie. Search one point below it at the root.
            int lower = root && alpha > Integer.MIN_VALUE ? alpha - 1 : alpha;
            Integer value = finish(sim, nextDepth, lower, beta);
            if (value == null || interrupted) {
                continue;
            }
            boolean main = game.getTurnStepType() == PhaseStep.PRECOMBAT_MAIN
                    || game.getTurnStepType() == PhaseStep.POSTCOMBAT_MAIN;
            boolean winning = value == (maximize ? GameStateEvaluator2.WIN_GAME_SCORE : GameStateEvaluator2.LOSE_GAME_SCORE);
            // Prefer an equivalent immediate play in main phases when
            // it uses a card in hand or improved the previous iteration.
            boolean usefulNow = root && published != null && !(published.play instanceof PassAbility)
                    && move.play != null && move.key().equals(published.key());
            boolean preferNow = (winning || (main && (move.play instanceof SpellAbility || usefulNow
                    || (move.play != null && move.play.getZone() == Zone.HAND))))
                    && best != null && best.play instanceof PassAbility;
            boolean defer = !winning && !main && move.play instanceof PassAbility;
            if (best == null || (maximize ? value > best.value : value < best.value)
                    || (value == best.value && (preferNow || defer))) {
                best = new Result(move.play, move.plan, value);
                if (root && !completedDepth) {
                    published = best;
                }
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

    private static int evaluate(Game game, UUID player) {
        int score = GameStateEvaluator2.evaluate(player, game, false).getTotalScore();
        if (game.checkIfGameIsOver()) {
            return score;
        }
        // Preserve board presence when both players are healthy. At low life
        // the evaluator's steep survival curve takes precedence.
        for (Player current : game.getPlayers().values()) {
            int reserve = Math.max(0, Math.min(20, current.getLife()) - 10);
            int adjustment = -100 * reserve;
            for (Permanent permanent : game.getBattlefield().getAllActivePermanents(current.getId())) {
                if (permanent.isTapped()) {
                    adjustment += permanent.isCreature(game) ? -80 : ArtificialScoringSystem.getTappedScore(game, permanent);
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
        return plans;
    }
}
