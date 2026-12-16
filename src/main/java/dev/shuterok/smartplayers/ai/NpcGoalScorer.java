package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/**
 * Adds situational and profession-aware intent to the live NPC task planner.
 *
 * Base priorities still express hard survival and project urgency. These small,
 * explainable adjustments only break ties and prevent generic gathering from
 * dominating when an NPC is already carrying enough materials.
 */
public final class NpcGoalScorer {
    private NpcGoalScorer() {
    }

    public static int score(NpcProfile profile, String taskId, int basePriority) {
        if (basePriority < 0 || profile == null || taskId == null || taskId.isBlank()) {
            return basePriority;
        }

        int score = basePriority;
        String profession = profile.profession == null ? "wanderer" : profile.profession;

        // Professions are preferences, never hard locks. Survival needs and active
        // construction keep their base urgency and can still override these bonuses.
        switch (profession) {
            case "lumberjack" -> {
                if ("resource_gather".equals(taskId)) score += 16;
                if ("starter_home".equals(taskId)) score += 4;
            }
            case "miner" -> {
                if ("resource_gather".equals(taskId)) score += 14;
                if ("nether_expedition".equals(taskId)) score += 8;
            }
            case "farmer" -> {
                if ("food".equals(taskId)) score += 8;
                if ("resource_gather".equals(taskId)) score += 4;
                if ("farm_work".equals(taskId)) score += 30;
            }
            case "builder" -> {
                if ("construction".equals(taskId) || "starter_home".equals(taskId)) score += 14;
                if ("facility_build".equals(taskId)) score += 8;
                if ("resource_gather".equals(taskId)) score += 6;
            }
            case "trader" -> {
                if ("facility_build".equals(taskId)) score += 6;
                if ("resource_gather".equals(taskId)) score += 4;
            }
            case "hunter" -> {
                if ("explore".equals(taskId)) score += 4;
            }
            default -> {
                if ("explore".equals(taskId)) score += 5;
            }
        }

        if ("resource_gather".equals(taskId)) {
            int occupiedSlots = profile.usedInventorySlots();
            if (occupiedSlots >= 30) score -= 24;
            else if (occupiedSlots >= 24) score -= 12;

            // Early in a life, wood is a real bottleneck for the first home. Once
            // the starter-home reserve is met, stop treating more logs as urgent.
            if (!profile.homeBuilt) {
                int logsNeeded = Math.max(0, 14 - profile.totalLogs());
                score += Math.min(18, logsNeeded);
                if (logsNeeded == 0) score -= 8;
            }
        } else if ("starter_home".equals(taskId) && profile.totalLogs() >= 14) {
            score += 10;
        } else if ("home_furnishing".equals(taskId) && profile.homeBuilt && !profile.homeFurnished) {
            score += 8;
        }

        score = NpcIndividualStrategy.adjustTaskPriority(profile, taskId, score);
        // Felling one tree can require many separate block placements. Keep the
        // gathering/progression objective committed until the captured log component
        // is exhausted; emergency food, explicit commands and combat still pre-empt it.
        boolean emergencySurvival = profile.health <= 8 || profile.hunger <= 35;
        if (profile.treeHarvestActive && !emergencySurvival
                && ("resource_gather".equals(taskId) || "strategic_progression".equals(taskId))) {
            score += 105;
        }
        return Math.max(0, Math.min(250, score));
    }
}
