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
