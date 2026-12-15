package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The single policy entry point for autonomous goal selection.
 *
 * It ranks currently feasible goals, applies retry memory and task hysteresis, then
 * hands the selected goal to NpcTaskPlanner for lifecycle/watchdog bookkeeping.
 * It deliberately does not execute game actions.
 */
public final class NpcDecisionController {
    private static final int SWITCH_MARGIN = 16;

    private NpcDecisionController() {
    }

    public record Candidate(String id, int basePriority) {
        public Candidate {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("Goal id must not be blank");
            }
        }
    }

    public record Decision(
            String taskId,
            int score,
            String reason,
            List<NpcGoalScorer.ScoredGoal> rankedGoals
    ) {
        public Decision {
            taskId = taskId == null || taskId.isBlank() ? "idle" : taskId;
            reason = reason == null ? "" : reason;
            rankedGoals = rankedGoals == null ? List.of() : List.copyOf(rankedGoals);
        }

        public boolean selected(String id) {
            return id != null && id.equals(taskId);
        }
    }

    public static Decision decide(NpcProfile profile, long now, Candidate... candidates) {
        if (profile == null) {
            return new Decision("idle", 0, "no NPC profile is available", List.of());
        }

        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        if (profile.taskFailures == null) profile.taskFailures = new java.util.HashMap<>();
        profile.taskCooldowns.entrySet().removeIf(entry -> entry.getKey() == null
                || entry.getKey().isBlank() || entry.getValue() == null || entry.getValue() <= now);

        if (profile.activeTask != null && !"idle".equals(profile.activeTask)
                && profile.activeTaskDeadline > 0L && now >= profile.activeTaskDeadline) {
            NpcTaskPlanner.fail(profile, now);
        }

        NpcDecisionContext context = NpcDecisionContext.capture(profile, now);
        List<NpcGoalScorer.ScoredGoal> ranked = new ArrayList<>();
        NpcGoalScorer.ScoredGoal best = null;
        NpcGoalScorer.ScoredGoal current = null;

        if (candidates != null) {
            for (Candidate candidate : candidates) {
                if (candidate == null || candidate.basePriority() < 0
                        || context.isCoolingDown(candidate.id())
                        || ("resource_gather".equals(candidate.id()) && !context.hasInventorySpace())) {
                    continue;
                }

                NpcGoalScorer.ScoredGoal evaluated = NpcGoalScorer.evaluate(
                        context, candidate.id(), candidate.basePriority());
                ranked.add(evaluated);
                if (evaluated.id().equals(context.activeTask())) current = evaluated;
                if (best == null || evaluated.score() > best.score()) best = evaluated;
            }
        }

        ranked.sort(Comparator.comparingInt(NpcGoalScorer.ScoredGoal::score).reversed());

        boolean currentWouldReplaceLeader = current != null && best != null
                && !current.id().equals(best.id());
        boolean retainedCurrent = current != null
                && (best == null || current.score() + SWITCH_MARGIN >= best.score());
        if (retainedCurrent) best = current;

        if (best == null) {
            profile.activeTask = "idle";
            profile.activeTaskSince = now;
            profile.activeTaskDeadline = 0L;
            return new Decision("idle", 0, "no feasible goal is currently available", ranked);
        }

        NpcTaskPlanner.activate(profile, best.id(), now);
        String reason = best.explanation();
        if (retainedCurrent && currentWouldReplaceLeader) {
            reason += "; kept the current goal because the best alternative is within "
                    + SWITCH_MARGIN + " points";
        }

        return new Decision(best.id(), best.score(), reason, ranked);
    }

    /**
     * Compatibility bridge for callers that still construct candidates through
     * NpcTaskPlanner. New decision code should use this controller directly.
     */
    static Decision decide(NpcProfile profile, long now, NpcTaskPlanner.Candidate... candidates) {
        if (candidates == null) return decide(profile, now, (Candidate[]) null);
        Candidate[] converted = new Candidate[candidates.length];
        for (int i = 0; i < candidates.length; i++) {
            NpcTaskPlanner.Candidate candidate = candidates[i];
            converted[i] = candidate == null ? null : new Candidate(candidate.id(), candidate.priority());
        }
        return decide(profile, now, converted);
    }
}
