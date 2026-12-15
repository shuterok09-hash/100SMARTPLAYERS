package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

import java.util.HashMap;
import java.util.Map;

/**
 * Immutable snapshot of the facts used while choosing an autonomous goal.
 *
 * Capturing once prevents different goal scorers from observing different inventory
 * or profession values during the same decision pass, and keeps policy code independent
 * from the mutable save model.
 */
public record NpcDecisionContext(
        String profession,
        int hunger,
        int foodCount,
        int inventorySlots,
        int totalLogs,
        boolean hasInventorySpace,
        boolean homeBuilt,
        boolean homeFurnished,
        String activeTask,
        long now,
        Map<String, Long> taskCooldowns
) {
    public NpcDecisionContext {
        profession = profession == null || profession.isBlank() ? "wanderer" : profession;
        activeTask = activeTask == null || activeTask.isBlank() ? "idle" : activeTask;

        Map<String, Long> safeCooldowns = new HashMap<>();
        if (taskCooldowns != null) {
            taskCooldowns.forEach((id, retryAt) -> {
                if (id != null && !id.isBlank() && retryAt != null) {
                    safeCooldowns.put(id, retryAt);
                }
            });
        }
        taskCooldowns = Map.copyOf(safeCooldowns);
    }

    public static NpcDecisionContext capture(NpcProfile profile, long now) {
        if (profile == null) {
            return new NpcDecisionContext("wanderer", 100, 0, 0, 0,
                    true, false, false, "idle", now, Map.of());
        }

        return new NpcDecisionContext(
                profile.profession,
                profile.hunger,
                profile.totalFood(),
                profile.usedInventorySlots(),
                profile.totalLogs(),
                profile.hasInventorySpace(),
                profile.homeBuilt,
                profile.homeFurnished,
                profile.activeTask,
                now,
                profile.taskCooldowns
        );
    }

    public boolean isCoolingDown(String taskId) {
        return taskCooldowns.getOrDefault(taskId, 0L) > now;
    }
}
