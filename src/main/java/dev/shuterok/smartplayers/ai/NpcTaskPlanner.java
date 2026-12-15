package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/**
 * Owns the lifecycle of the currently selected task: activation, progress deadlines,
 * completion and exponential retry backoff. Goal ranking lives in NpcDecisionController.
 */
public final class NpcTaskPlanner {
    private static final long DEFAULT_TASK_TIMEOUT = 1_200L;

    private NpcTaskPlanner() {
    }

    public record Candidate(String id, int priority) {
        public Candidate {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Task id must not be blank");
        }
    }

    /**
     * Backward-compatible entry point. The policy decision is delegated to the
     * centralized controller; this method remains for existing callers and tests.
     */
    public static String select(NpcProfile profile, long now, Candidate... candidates) {
        return NpcDecisionController.decide(profile, now, candidates).taskId();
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
