package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcSurvivalGoalPolicyTest {
    @Test
    void farmerUsesEarlierFoodThresholdAndLargerReserve() {
        NpcProfile farmer = new NpcProfile("farmer", "Farmer", -1, 0, 64, 0);
        farmer.profession = "farmer";
        farmer.hunger = 79;

        assertTrue(NpcSurvivalGoalPolicy.needsFood(farmer));
        assertEquals(80, NpcSurvivalGoalPolicy.foodThreshold(farmer.profession));
        assertEquals(4, NpcSurvivalGoalPolicy.foodReserve(farmer.profession));
    }

    @Test
    void nonFarmerUsesStandardFoodThresholdAndReserve() {
        NpcProfile wanderer = new NpcProfile("wanderer", "Wanderer", -1, 0, 64, 0);
        wanderer.profession = "wanderer";
        wanderer.hunger = 64;

        assertTrue(NpcSurvivalGoalPolicy.needsFood(wanderer));
        assertEquals(65, NpcSurvivalGoalPolicy.foodThreshold(wanderer.profession));
        assertEquals(2, NpcSurvivalGoalPolicy.foodReserve(wanderer.profession));
    }

    @Test
    void foodGoalStopsWhenProfessionSpecificReserveIsMet() {
        NpcProfile farmer = new NpcProfile("farmer", "Farmer", -1, 0, 64, 0);
        farmer.profession = "farmer";
        farmer.hunger = 30;
        farmer.addItem("minecraft:bread", 4);

        NpcProfile wanderer = new NpcProfile("wanderer", "Wanderer", -1, 0, 64, 0);
        wanderer.profession = "wanderer";
        wanderer.hunger = 30;
        wanderer.addItem("minecraft:bread", 2);

        assertFalse(NpcSurvivalGoalPolicy.needsFood(farmer));
        assertFalse(NpcSurvivalGoalPolicy.needsFood(wanderer));
    }

    @Test
    void thresholdIsStrictAndDoesNotTriggerAtTheBoundary() {
        NpcProfile farmer = new NpcProfile("farmer", "Farmer", -1, 0, 64, 0);
        farmer.profession = "farmer";
        farmer.hunger = 80;

        NpcProfile wanderer = new NpcProfile("wanderer", "Wanderer", -1, 0, 64, 0);
        wanderer.hunger = 65;

        assertFalse(NpcSurvivalGoalPolicy.needsFood(farmer));
        assertFalse(NpcSurvivalGoalPolicy.needsFood(wanderer));
    }

    @Test
    void missingProfileCannotCreateASurvivalGoal() {
        assertFalse(NpcSurvivalGoalPolicy.needsFood(null));
    }
}
