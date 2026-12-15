package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/**
 * Shared base urgency for goals that can run in both live and virtual modes.
 *
 * Feasibility is mode-specific, but a common goal must not become more important
 * merely because its NPC crossed a chunk-loading boundary.
 */
public final class NpcGoalPriorityPolicy {
    private static final int FOOD_URGENT = 160;
    private static final int FOOD_NORMAL = 92;

    private NpcGoalPriorityPolicy() {
    }

    public static NpcDecisionController.Candidate candidate(
            String goalId, boolean available, NpcProfile profile) {
        if (goalId == null || goalId.isBlank()) {
            throw new IllegalArgumentException("Goal id must not be blank");
        }
        return new NpcDecisionController.Candidate(
                goalId, available ? basePriority(goalId, profile) : -1);
    }

    public static int basePriority(String goalId, NpcProfile profile) {
        if (goalId == null) return -1;
        return switch (goalId) {
            case "food" -> profile != null && profile.hunger <= 20 ? FOOD_URGENT : FOOD_NORMAL;
            case "construction" -> 100;
            case "starter_home" -> 94;
            case "home_furnishing" -> 74;
            case "house_upgrade" -> 56;
            case "smelting" -> 72;
            case "crafting" -> 70;
            case "equipment_work" -> 58;
            case "enchanting" -> 52;
            case "facility_build" -> 44;
            case "resource_gather" -> 34;
            case "explore" -> 1;
            default -> -1;
        };
    }
}
