package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/**
 * Gives every NPC a stable, individual decision profile.
 *
 * Traits are derived only from this NPC's persistent identity. Group and clan membership
 * are deliberately not consulted: affiliations are social relationships, not a shared
 * command structure or a source of team-wide objectives.
 */
public final class NpcIndividualStrategy {
    public enum Focus {
        SURVIVAL,
        SETTLEMENT,
        EQUIPMENT,
        STOCKPILE,
        EXPLORATION
    }

    public record Traits(
            int riskTolerance,
            int explorationDrive,
            int resourceReserve,
            int craftsmanship,
            int tradeAffinity) {
    }

    private NpcIndividualStrategy() {
    }

    /** Stable across reloads and independent for every UUID; no shared random state. */
    public static Traits traits(NpcProfile profile) {
        String identity = identity(profile);
        return new Traits(
                trait(identity, 0x13579BDF),
                trait(identity, 0x2468ACE1),
                trait(identity, 0x51ED270B),
                trait(identity, 0x6C8E9CF5),
                trait(identity, 0x7F4A7C15));
    }

    /**
     * Selects a personal strategic focus from this NPC's own condition and life progress.
     * The focus is intentionally recomputed from persisted state, so it cannot drift
     * from inventory, hunger, equipment, or home state after a save/load.
     */
    public static Focus focus(NpcProfile profile) {
        if (profile == null) return Focus.EXPLORATION;

        if (!profile.alive || profile.health <= 8 || profile.hunger <= 18
                || (profile.hunger <= 35 && profile.totalFood() == 0)) {
            return Focus.SURVIVAL;
        }
        if (!profile.homeBuilt || !profile.homeFurnished) {
            return Focus.SETTLEMENT;
        }
        if ("iron_armor".equals(profile.strategicGoal)) {
            return Focus.EQUIPMENT;
        }
        if (profile.usedInventorySlots() >= 31) {
            return Focus.STOCKPILE;
        }
        return Focus.EXPLORATION;
    }

    /**
     * Adds personal long-term focus and temperament to the normal task score.
     * Survival needs remain hard priorities; professions and personality only bias choices.
     */
    public static int adjustTaskPriority(NpcProfile profile, String taskId, int basePriority) {
        if (profile == null || taskId == null || basePriority < 0) return basePriority;

        Traits traits = traits(profile);
        int score = basePriority;

        switch (focus(profile)) {
            case SURVIVAL -> {
                if ("food".equals(taskId)) score += 12;
            }
            case SETTLEMENT -> {
                if ("starter_home".equals(taskId) || "home_furnishing".equals(taskId)) score += 12;
                // Keep settlement motivation meaningful but below emergency survival:
                // the task planner's switch margin must not let a home project delay food.
                if ("construction".equals(taskId) || "house_upgrade".equals(taskId)) score += 3;
                if ("resource_gather".equals(taskId)) score += 5;
            }
            case EQUIPMENT -> {
                if ("strategic_progression".equals(taskId)) score += 14;
                if ("smelting".equals(taskId) || "equipment_work".equals(taskId)) score += 8;
                if ("crafting".equals(taskId) || "enchanting".equals(taskId)) score += 5;
            }
            case STOCKPILE -> {
                if ("resource_gather".equals(taskId)) score -= 14;
                if ("explore".equals(taskId)) score += 4;
            }
            case EXPLORATION -> {
                if ("explore".equals(taskId)) score += 9;
            }
        }

        if ("explore".equals(taskId)) {
            score += (traits.explorationDrive() - 50) / 5;
            score += (traits.riskTolerance() - 50) / 20;
        } else if ("nether_expedition".equals(taskId)) {
            score += (traits.riskTolerance() - 50) / 4;
            if (profile.health < 14) score -= (14 - profile.health) * 3;
            if (profile.hunger < 50) score -= (50 - profile.hunger) / 2;
            if (profile.totalFood() < 4) score -= 12;
        } else if ("resource_gather".equals(taskId)) {
            score += (traits.resourceReserve() - 50) / 25;
        } else if ("starter_home".equals(taskId) || "home_furnishing".equals(taskId)
                || "construction".equals(taskId) || "house_upgrade".equals(taskId)
                || "facility_build".equals(taskId)) {
            score += (traits.craftsmanship() - 50) / 12;
        } else if ("trade".equals(taskId) || "trading".equals(taskId)) {
            score += (traits.tradeAffinity() - 50) / 5;
        }

        // Never let an adventurous temperament override a dangerously weak state.
        if (("explore".equals(taskId) || "nether_expedition".equals(taskId))
                && profile.health < 10) {
            score -= 16;
        }
        return Math.max(0, Math.min(250, score));
    }

    /** Personal danger aversion changes how expensive nearby threats feel. */
    public static int dangerPenalty(NpcProfile profile, int danger) {
        if (profile == null || danger <= 0) return 0;
        int caution = 9 + (100 - traits(profile).riskTolerance()) / 8;
        if (profile.health < 12) caution += 5;
        if (profile.hunger < 35) caution += 4;
        return danger * caution;
    }

    /** Dangerous biomes are not equally attractive to every individual. */
    public static int biomeRiskPenalty(NpcProfile profile, int biomeRisk) {
        if (biomeRisk <= 0) return 0;
        int cautionPercent = 65 + (100 - traits(profile).riskTolerance());
        return biomeRisk * cautionPercent / 100;
    }

    public static int explorationNoveltyBonus(NpcProfile profile) {
        return profile == null ? 0 : traits(profile).explorationDrive() / 10;
    }

    public static int resourceReserve(NpcProfile profile) {
        return profile == null ? 50 : traits(profile).resourceReserve();
    }

    private static String identity(NpcProfile profile) {
        if (profile == null) return "null-profile";
        if (profile.uuid != null && !profile.uuid.isBlank()) return profile.uuid;
        if (profile.name != null && !profile.name.isBlank()) return profile.name;
        return "unnamed-npc";
    }

    private static int trait(String identity, int salt) {
        int value = identity.hashCode() ^ salt;
        value ^= value >>> 16;
        value *= 0x7feb352d;
        value ^= value >>> 15;
        value *= 0x846ca68b;
        value ^= value >>> 16;
        return Math.floorMod(value, 101);
    }
}
