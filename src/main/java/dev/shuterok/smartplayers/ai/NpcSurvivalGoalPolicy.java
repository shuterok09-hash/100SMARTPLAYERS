package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/**
 * Shared survival-goal availability rules for live entities and off-screen simulation.
 *
 * The action that supplies food differs by execution mode, but the point at which food
 * becomes an urgent goal must not depend on whether a nearby player loaded the NPC.
 */
public final class NpcSurvivalGoalPolicy {
    private static final int FARMER_FOOD_THRESHOLD = 80;
    private static final int DEFAULT_FOOD_THRESHOLD = 65;
    private static final int FARMER_FOOD_RESERVE = 4;
    private static final int DEFAULT_FOOD_RESERVE = 2;

    private NpcSurvivalGoalPolicy() {
    }

    public static int foodThreshold(String profession) {
        return "farmer".equals(profession) ? FARMER_FOOD_THRESHOLD : DEFAULT_FOOD_THRESHOLD;
    }

    public static int foodReserve(String profession) {
        return "farmer".equals(profession) ? FARMER_FOOD_RESERVE : DEFAULT_FOOD_RESERVE;
    }

    public static boolean needsFood(NpcProfile profile) {
        return profile != null
                && profile.hunger < foodThreshold(profile.profession)
                && profile.totalFood() < foodReserve(profile.profession);
    }
}
