package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/**
 * Selects one autonomous objective at a time, keeping it stable until it is completed,
 * invalidated, or superseded by a materially more urgent need.
 */
public final class NpcTaskPlanner {
    private static final int SWITCH_MARGIN = 16;
    private static final long DEFAULT_TASK_TIMEOUT = 1_200L;

    private NpcTaskPlanner() {
    }

    public record Candidate(String id, int priority) {
        public Candidate {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Task id must not be blank");
        }
    }

    public static String select(NpcProfile profile, long now, Candidate... candidates) {
        if (profile == null) return "idle";
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        if (profile.taskFailures == null) profile.taskFailures = new java.util.HashMap<>();
        profile.taskCooldowns.entrySet().removeIf(entry -> entry.getKey() == null
                || entry.getKey().isBlank() || entry.getValue() == null || entry.getValue() <= now);

        if (profile.activeTask != null && !"idle".equals(profile.activeTask)
                && profile.activeTaskDeadline > 0L && now >= profile.activeTaskDeadline) {
            fail(profile, now);
        }

        Candidate best = null;
        Candidate current = null;
        if (candidates != null) {
            for (Candidate candidate : candidates) {
                if (candidate == null || candidate.priority() < 0) continue;
                long retryAt = profile.taskCooldowns.getOrDefault(candidate.id(), 0L);
                if (retryAt > now) continue;

                // Evaluate the same candidate against this NPC's current profession,
                // material reserves and inventory pressure. The existing switch margin
                // still prevents small score changes from making the NPC oscillate.
                int personalScore = NpcGoalScorer.score(profile, candidate.id(), candidate.priority());
                int failures = Math.max(0, profile.taskFailures.getOrDefault(candidate.id(), 0));
                int learnedFailurePenalty = Math.min(24, failures * 6);
                Candidate evaluated = new Candidate(candidate.id(),
                        Math.max(0, personalScore - learnedFailurePenalty));
                if (evaluated.id().equals(profile.activeTask)) current = evaluated;
                if (best == null || evaluated.priority() > best.priority()) best = evaluated;
            }
        }

        if (current != null && (best == null || current.priority() + SWITCH_MARGIN >= best.priority())) {
            best = current;
        }
        if (best == null) {
            profile.activeTask = "idle";
            profile.activeTaskSince = now;
            profile.activeTaskDeadline = 0L;
            return profile.activeTask;
        }

        activate(profile, best.id(), now);
        return profile.activeTask;
    }

    public static void activate(NpcProfile profile, String task, long now) {
        if (profile == null || task == null || task.isBlank()) return;
        if (!task.equals(profile.activeTask)) {
            profile.activeTask = task;
            profile.activeTaskSince = now;
            profile.activeTaskDeadline = now + DEFAULT_TASK_TIMEOUT;
            profile.taskSwitches++;
        }
    }

    /** Extend the watchdog only when the caller has observed concrete task progress. */
    public static void renew(NpcProfile profile, long now, long timeoutTicks) {
        if (profile == null || profile.activeTask == null || "idle".equals(profile.activeTask)) return;
        profile.activeTaskDeadline = now + Math.max(1L, timeoutTicks);
    }

    /** Mark an objective complete and clear its failure streak. */
    public static void complete(NpcProfile profile) {
        if (profile == null) return;
        String task = profile.activeTask;
        if (profile.taskFailures != null) profile.taskFailures.remove(task);
        profile.activeTask = "idle";
        profile.activeTaskSince = 0L;
        profile.activeTaskDeadline = 0L;
    }

    /** Back off a failed objective exponentially so blocked work cannot monopolize the brain. */
    public static void fail(NpcProfile profile, long now) {
        if (profile == null || profile.activeTask == null || "idle".equals(profile.activeTask)) return;
        if (profile.taskFailures == null) profile.taskFailures = new java.util.HashMap<>();
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        String task = profile.activeTask;
        int failures = Math.min(6, profile.taskFailures.getOrDefault(task, 0) + 1);
        profile.taskFailures.put(task, failures);
        long backoff = Math.min(1_200L, 40L << (failures - 1));
        profile.taskCooldowns.put(task, now + backoff);
        profile.activeTask = "idle";
        profile.activeTaskSince = 0L;
        profile.activeTaskDeadline = 0L;
    }
}
