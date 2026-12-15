package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Persists a compact, stable explanation of the last autonomous decision.
 *
 * The trace is updated only when the chosen task, score, explanation or ranked list changes,
 * avoiding dirtying the world save on every NPC tick.
 */
public final class NpcDecisionTrace {
    private NpcDecisionTrace() {
    }

    public static boolean record(NpcProfile profile,
                                 NpcDecisionController.Decision decision,
                                 long now) {
        if (profile == null || decision == null) return false;

        String ranking = decision.rankedGoals().stream()
                .map(goal -> goal.id() + "=" + goal.score())
                .collect(Collectors.joining(", "));

        if (Objects.equals(profile.lastDecisionTask, decision.taskId())
                && profile.lastDecisionScore == decision.score()
                && Objects.equals(profile.lastDecisionReason, decision.reason())
                && Objects.equals(profile.lastDecisionRanking, ranking)) {
            return false;
        }

        profile.lastDecisionTask = decision.taskId();
        profile.lastDecisionScore = decision.score();
        profile.lastDecisionReason = decision.reason();
        profile.lastDecisionRanking = ranking;
        profile.lastDecisionTick = now;
        return true;
    }
    public static String describe(NpcProfile profile) {
        if (profile == null) return "last decision: unavailable";
        boolean noStoredDecision = (profile.lastDecisionTask == null
                || profile.lastDecisionTask.isBlank() || "idle".equals(profile.lastDecisionTask))
                && (profile.lastDecisionReason == null || profile.lastDecisionReason.isBlank())
                && (profile.lastDecisionRanking == null || profile.lastDecisionRanking.isBlank())
                && profile.lastDecisionTick == 0L && profile.lastDecisionScore == 0;
        if (noStoredDecision) return "last decision: not recorded";
        String reason = profile.lastDecisionReason == null || profile.lastDecisionReason.isBlank()
                ? "no explanation recorded" : profile.lastDecisionReason;
        String ranking = profile.lastDecisionRanking == null || profile.lastDecisionRanking.isBlank()
                ? "no alternatives recorded" : profile.lastDecisionRanking;
        return "last decision: " + profile.lastDecisionTask
                + " | score " + profile.lastDecisionScore
                + " | tick " + profile.lastDecisionTick
                + " | " + reason
                + " | candidates: " + ranking;
    }

}
