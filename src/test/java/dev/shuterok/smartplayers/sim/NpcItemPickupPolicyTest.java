package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcItemPickupPolicyTest {
    @Test
    void preciousItemsOutrankLowDemandClutter() {
        assertTrue(NpcItemPickupPolicy.score("minecraft:diamond_block", "wanderer", 100, 0)
                > NpcItemPickupPolicy.score("minecraft:gravel", "wanderer", 100, 0));
        assertTrue(NpcItemPickupPolicy.shouldPickUp("minecraft:diamond_block", "wanderer", 100, 0));
        assertFalse(NpcItemPickupPolicy.shouldPickUp("minecraft:kelp", "wanderer", 100, 0));
    }

    @Test
    void hungerAndProfessionInfluencePickupPriority() {
        assertTrue(NpcItemPickupPolicy.score("minecraft:bread", "wanderer", 20, 0)
                > NpcItemPickupPolicy.score("minecraft:bread", "wanderer", 100, 0));
        assertTrue(NpcItemPickupPolicy.score("minecraft:wheat_seeds", "farmer", 100, 0)
                > NpcItemPickupPolicy.score("minecraft:wheat_seeds", "hunter", 100, 0));
    }

    @Test
    void woolIsPrioritizedAsARealHomeBuildingMaterial() {
        assertTrue(NpcItemPickupPolicy.shouldPickUp(
                "minecraft:white_wool", "wanderer", 100, 0));
        assertTrue(NpcItemPickupPolicy.score(
                "minecraft:white_wool", "wanderer", 100, 0)
                > NpcItemPickupPolicy.score("minecraft:gravel", "wanderer", 100, 0));
    }

    @Test
    void inventoryCapacityIsBounded() {
        assertEquals(2304, NpcItemPickupPolicy.remainingCapacity(0));
        assertEquals(4, NpcItemPickupPolicy.remainingCapacity(2300));
        assertEquals(0, NpcItemPickupPolicy.remainingCapacity(3000));
    }
}
