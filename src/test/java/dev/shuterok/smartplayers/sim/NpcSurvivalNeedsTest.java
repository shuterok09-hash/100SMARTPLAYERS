package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcSurvivalNeedsTest {
    @Test
    void liveAndOffscreenProfilesUseTheSameHungerAndStarvationRules() {
        NpcProfile live = new NpcProfile("live", "Live", -1, 0, 64, 0);
        NpcProfile offscreen = new NpcProfile("offscreen", "Offscreen", -1, 0, 64, 0);
        for (NpcProfile profile : new NpcProfile[]{live, offscreen}) {
            profile.hunger = 3;
            profile.health = 12;
            profile.lastFoodTick = 1_000L;
            profile.foodClockInitialized = true;
            profile.lastStarvationTick = -1L;
        }

        long now = 1_000L + 1_200L * 6L + 400L;
        for (NpcProfile profile : new NpcProfile[]{live, offscreen}) {
            NpcSurvivalNeeds.advanceHunger(profile, now);
            assertEquals(0, NpcSurvivalNeeds.advanceStarvation(profile, now));
            int damage = NpcSurvivalNeeds.advanceStarvation(profile, now + 400L);
            profile.health = Math.max(0, profile.health - damage);
        }

        assertEquals(live.hunger, offscreen.hunger);
        assertEquals(live.health, offscreen.health);
        assertEquals(0, live.hunger);
        assertEquals(10, live.health);
    }

    @Test
    void firstFoodIntervalStartsAtWorldTickZeroWithoutAnExtraDelay() {
        NpcProfile profile = new NpcProfile("tick-zero", "Tick Zero", -1, 0, 64, 0);
        profile.hunger = 100;

        assertEquals(0, NpcSurvivalNeeds.advanceHunger(profile, 0L));
        assertEquals(0L, profile.lastFoodTick);
        assertTrue(profile.foodClockInitialized);
        assertEquals(1, NpcSurvivalNeeds.advanceHunger(profile, 1_200L));
        assertEquals(99, profile.hunger);
        assertEquals(1_200L, profile.lastFoodTick);
    }

    @Test
    void hungryNpcCanEatFoodDirectlyWithoutAnInventorySlot() {
        NpcProfile profile = new NpcProfile("full-and-hungry", "Full", -1, 0, 64, 0);
        profile.hunger = 10;
        profile.addItem("minecraft:oak_log", NpcProfile.INVENTORY_SLOTS * 64);
        assertFalse(profile.hasInventorySpace());

        assertTrue(NpcSurvivalNeeds.eatFoodItem(profile, "minecraft:sweet_berries"));
        assertEquals(22, profile.hunger);
        assertEquals(0, profile.countItem("minecraft:sweet_berries"));
        assertFalse(NpcSurvivalNeeds.eatFoodItem(profile, "minecraft:stone"));
    }

    @Test
    void injuredAndWellFedNpcCanChooseAHighNutritionHealingMeal() {
        NpcProfile profile = new NpcProfile("wounded", "Wounded", -1, 0, 64, 0);
        profile.hunger = 100;
        profile.addItem("minecraft:sweet_berries", 3);
        profile.addItem("minecraft:cooked_beef", 2);

        assertEquals("minecraft:cooked_beef", NpcSurvivalNeeds.consumeFoodForHealing(profile));
        assertEquals(100, profile.hunger);
        assertEquals(1, profile.countItem("minecraft:cooked_beef"));
        assertEquals(3, profile.countItem("minecraft:sweet_berries"));
    }

    @Test
    void healingMealIsNotConsumedWhenNoSuitableFoodExists() {
        NpcProfile profile = new NpcProfile("empty", "Empty", -1, 0, 64, 0);
        profile.hunger = 100;
        profile.addItem("minecraft:rotten_flesh", 2);
        profile.addItem("minecraft:spider_eye", 1);

        assertEquals("", NpcSurvivalNeeds.consumeFoodForHealing(profile));
        assertEquals(2, profile.countItem("minecraft:rotten_flesh"));
        assertEquals(1, profile.countItem("minecraft:spider_eye"));
    }

    @Test
    void soupAndHoneyRestoreTheirEmptyContainers() {
        NpcProfile stew = new NpcProfile("stew", "Stew", -1, 0, 64, 0);
        stew.hunger = 20;
        stew.addItem("minecraft:mushroom_stew", 1);
        assertEquals("minecraft:mushroom_stew", NpcSurvivalNeeds.consumeFood(stew));
        assertEquals(1, stew.countItem("minecraft:bowl"));

        NpcProfile honey = new NpcProfile("honey", "Honey", -1, 0, 64, 0);
        honey.hunger = 20;
        honey.addItem("minecraft:honey_bottle", 1);
        assertEquals("minecraft:honey_bottle", NpcSurvivalNeeds.consumeFood(honey));
        assertEquals(1, honey.countItem("minecraft:glass_bottle"));
    }

    @Test
    void mealSelectionUsesNutritionAndConsumesOnlyOneItem() {
        NpcProfile profile = new NpcProfile("food", "Food", -1, 0, 64, 0);
        profile.hunger = 40;
        profile.addItem("minecraft:sweet_berries", 3);
        profile.addItem("minecraft:cooked_beef", 2);

        assertEquals("minecraft:cooked_beef", NpcSurvivalNeeds.consumeFood(profile));
        assertEquals(75, profile.hunger);
        assertEquals(1, profile.countItem("minecraft:cooked_beef"));
        assertEquals(3, profile.countItem("minecraft:sweet_berries"));
    }
}
