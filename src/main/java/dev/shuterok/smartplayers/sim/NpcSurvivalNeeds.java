package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;

import java.util.Comparator;

/** Shared hunger, food selection and starvation rules for live and off-screen NPCs. */
public final class NpcSurvivalNeeds {
    public static final long HUNGER_INTERVAL_TICKS = 1_200L;
    public static final long STARVATION_INTERVAL_TICKS = 200L;
    public static final int MAX_CATCH_UP_INTERVALS = 8;
    public static final int HEALTH_PER_MEAL = 2;

    private NpcSurvivalNeeds() {
    }

    /** Advance hunger in game-time units, independent of how often the NPC is scheduled. */
    public static int advanceHunger(NpcProfile profile, long now) {
        if (profile == null) return 0;
        if (!profile.foodClockInitialized || now < profile.lastFoodTick) {
            profile.foodClockInitialized = true;
            profile.lastFoodTick = now;
            return 0;
        }
        long intervals = Math.min(MAX_CATCH_UP_INTERVALS,
                Math.max(0L, (now - profile.lastFoodTick) / HUNGER_INTERVAL_TICKS));
        if (intervals <= 0L) return 0;
        int previous = profile.hunger;
        profile.hunger = Math.max(0, profile.hunger - (int) intervals);
        profile.lastFoodTick += intervals * HUNGER_INTERVAL_TICKS;
        return previous - profile.hunger;
    }

    /** Consume the most nourishing available food once hunger reaches the survival threshold. */
    public static String consumeFood(NpcProfile profile) {
        if (profile == null || profile.hunger > 65 || profile.totalFood() <= 0) return "";
        return profile.foodItemIds().stream()
                .filter(NpcProfile::isFood)
                .sorted(Comparator.comparingInt(NpcSurvivalNeeds::foodValue).reversed())
                .filter(itemId -> profile.takeItem(itemId, 1))
                .findFirst()
                .map(itemId -> {
                    eatFoodItem(profile, itemId);
                    return itemId;
                })
                .orElse("");
    }

    /**
     * Select a real meal for recovery even when the NPC is already well fed.
     * Low-value emergency foods are skipped: this is deliberate healing, not starvation rescue.
     */
    public static String consumeFoodForHealing(NpcProfile profile) {
        if (profile == null || profile.totalFood() <= 0) return "";
        return profile.foodItemIds().stream()
                .filter(NpcProfile::isFood)
                .filter(itemId -> foodValue(itemId) >= 8)
                .sorted(Comparator.comparingInt(NpcSurvivalNeeds::foodValue).reversed())
                .filter(itemId -> profile.takeItem(itemId, 1))
                .findFirst()
                .map(itemId -> {
                    eatFoodItem(profile, itemId);
                    return itemId;
                })
                .orElse("");
    }

    /** Eat a single physical or ground-stack item without needing an inventory slot. */
    public static boolean eatFoodItem(NpcProfile profile, String itemId) {
        if (profile == null || profile.hunger > 65 || !NpcProfile.isFood(itemId)) return false;
        profile.hunger = Math.min(100, profile.hunger + foodValue(itemId));
        String container = containerAfterEating(itemId);
        if (!container.isBlank() && profile.canAddItem(container, 1)) profile.addItem(container, 1);
        return true;
    }

    /** Returns the health damage to apply; callers use the same rule for entity and profile HP. */
    public static int advanceStarvation(NpcProfile profile, long now) {
        return profile == null ? 0
                : profile.advanceStarvation(now, STARVATION_INTERVAL_TICKS, 20);
    }

    private static String containerAfterEating(String itemId) {
        if (itemId == null) return "";
        if (itemId.endsWith(":beetroot_soup") || itemId.endsWith(":mushroom_stew")
                || itemId.endsWith(":rabbit_stew") || itemId.endsWith(":suspicious_stew")) {
            return "minecraft:bowl";
        }
        if (itemId.endsWith(":honey_bottle")) return "minecraft:glass_bottle";
        return "";
    }

    public static int foodValue(String itemId) {
        if (itemId == null) return 0;
        if (itemId.endsWith(":cooked_beef") || itemId.endsWith(":cooked_porkchop")
                || itemId.endsWith(":golden_carrot") || itemId.endsWith(":golden_apple")
                || itemId.endsWith(":enchanted_golden_apple")) return 35;
        if (itemId.endsWith(":bread") || itemId.endsWith(":baked_potato")
                || itemId.endsWith(":pumpkin_pie") || itemId.endsWith(":cooked_mutton")
                || itemId.endsWith(":cooked_chicken") || itemId.endsWith(":cooked_rabbit")
                || itemId.endsWith(":cooked_cod") || itemId.endsWith(":cooked_salmon")
                || itemId.endsWith(":beetroot_soup") || itemId.endsWith(":mushroom_stew")
                || itemId.endsWith(":rabbit_stew") || itemId.endsWith(":suspicious_stew")
                || itemId.endsWith(":honey_bottle")) return 25;
        if (itemId.endsWith(":apple") || itemId.endsWith(":carrot")
                || itemId.endsWith(":potato") || itemId.endsWith(":beetroot")
                || itemId.endsWith(":sweet_berries") || itemId.endsWith(":glow_berries")
                || itemId.endsWith(":melon_slice") || itemId.endsWith(":chorus_fruit")
                || itemId.endsWith(":tropical_fish")) return 12;
        if (itemId.endsWith(":cookie") || itemId.endsWith(":dried_kelp")) return 8;
        if (itemId.endsWith(":beef") || itemId.endsWith(":porkchop")
                || itemId.endsWith(":mutton") || itemId.endsWith(":chicken")
                || itemId.endsWith(":rabbit") || itemId.endsWith(":cod")
                || itemId.endsWith(":salmon")) return 15;
        if (itemId.endsWith(":rotten_flesh") || itemId.endsWith(":spider_eye")
                || itemId.endsWith(":pufferfish") || itemId.endsWith(":poisonous_potato")) return 3;
        return 12;
    }
}
