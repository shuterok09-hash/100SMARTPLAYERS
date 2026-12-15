package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

import java.util.ArrayList;
import java.util.List;

/**
 * Explainable, profile-aware utility scoring for autonomous NPC goals.
 *
 * The scorer is intentionally pure: it consumes an immutable decision snapshot and
 * returns a score with the modifiers that produced it. It does not mutate profile state.
 */
public final class NpcGoalScorer {
    private NpcGoalScorer() {
    }

    public record ScoredGoal(String id, int basePriority, int score, List<String> modifiers) {
        public ScoredGoal {
            modifiers = modifiers == null ? List.of() : List.copyOf(modifiers);
        }

        public String explanation() {
            if (score < 0) return id + " is not currently feasible";
            return id + " selected with score " + score + " (" + String.join("; ", modifiers) + ")";
        }
    }

    public static int score(NpcProfile profile, String taskId, int basePriority) {
        if (basePriority < 0 || profile == null || taskId == null || taskId.isBlank()) {
            return basePriority;
        }
        return evaluate(NpcDecisionContext.capture(profile, 0L), taskId, basePriority).score();
    }

    public static ScoredGoal evaluate(NpcDecisionContext context, String taskId, int basePriority) {
        if (taskId == null || taskId.isBlank()) {
            return new ScoredGoal("invalid", basePriority, -1, List.of("goal id is missing"));
        }
        if (basePriority < 0) {
            return new ScoredGoal(taskId, basePriority, -1, List.of("goal is not currently feasible"));
        }
        if (context == null) {
            return new ScoredGoal(taskId, basePriority, basePriority, List.of("base urgency " + basePriority));
        }

        int score = basePriority;
        List<String> modifiers = new ArrayList<>();
        modifiers.add("base urgency " + basePriority);

        int professionBonus = professionBonus(context.profession(), taskId);
        if (professionBonus != 0) {
            score += professionBonus;
            modifiers.add("profession " + context.profession() + " preference " + signed(professionBonus));
        }

        if ("food".equals(taskId)) {
            modifiers.add("hunger " + context.hunger() + "%; stored food " + context.foodCount());
        }

        if ("resource_gather".equals(taskId)) {
            if (context.inventorySlots() >= 30) {
                score -= 24;
                modifiers.add("inventory pressure " + signed(-24));
            } else if (context.inventorySlots() >= 24) {
                score -= 12;
                modifiers.add("inventory pressure " + signed(-12));
            }

            // Early in a life, wood is a real bottleneck for the first home. Once
            // the starter-home reserve is met, stop treating more logs as urgent.
            if (!context.homeBuilt()) {
                int logsNeeded = Math.max(0, 14 - context.totalLogs());
                int woodBonus = Math.min(18, logsNeeded);
                if (woodBonus > 0) {
                    score += woodBonus;
                    modifiers.add(logsNeeded + " logs still needed for the first home " + signed(woodBonus));
                } else {
                    score -= 8;
                    modifiers.add("starter-home log reserve already met " + signed(-8));
                }
            }
        } else if ("starter_home".equals(taskId) && context.totalLogs() >= 14) {
            score += 10;
            modifiers.add("starter-home materials are ready " + signed(10));
        } else if ("home_furnishing".equals(taskId) && context.homeBuilt() && !context.homeFurnished()) {
            score += 8;
            modifiers.add("built home still needs furnishing " + signed(8));
        }

        int clamped = Math.max(0, Math.min(250, score));
        if (clamped != score) modifiers.add("score clamped to " + clamped);
        return new ScoredGoal(taskId, basePriority, clamped, modifiers);
    }

    private static int professionBonus(String profession, String taskId) {
        return switch (profession == null ? "wanderer" : profession) {
            case "lumberjack" -> "resource_gather".equals(taskId) ? 16
                    : "starter_home".equals(taskId) ? 4 : 0;
            case "miner" -> "resource_gather".equals(taskId) ? 14
                    : "nether_expedition".equals(taskId) ? 8 : 0;
            case "farmer" -> "food".equals(taskId) ? 8
                    : "resource_gather".equals(taskId) ? 4 : 0;
            case "builder" -> "construction".equals(taskId) || "starter_home".equals(taskId) ? 14
                    : "facility_build".equals(taskId) ? 8
                    : "resource_gather".equals(taskId) ? 6 : 0;
            case "trader" -> "facility_build".equals(taskId) ? 6
                    : "resource_gather".equals(taskId) ? 4 : 0;
            case "hunter" -> "explore".equals(taskId) ? 4 : 0;
            default -> "explore".equals(taskId) ? 5 : 0;
        };
    }

    private static String signed(int value) {
        return value > 0 ? "+" + value : Integer.toString(value);
    }
}
