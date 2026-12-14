package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcProfileTest {
    @Test
    void inventoryAddsAndRemovesExactQuantities() {
        NpcProfile profile = new NpcProfile("npc-1", "Oak", 2, 0, 64, 0);

        profile.addItem("minecraft:oak_log", 12);
        assertEquals(12, profile.countItem("minecraft:oak_log"));
        assertTrue(profile.takeItem("minecraft:oak_log", 5));
        assertEquals(7, profile.countItem("minecraft:oak_log"));
        assertFalse(profile.takeItem("minecraft:oak_log", 8));
        assertEquals(7, profile.countItem("minecraft:oak_log"));
    }

    @Test
    void inventoryCapsEachItemAtThirtySixStacks() {
        NpcProfile profile = new NpcProfile("npc-2", "Birch", -1, 0, 64, 0);

        profile.addItem("minecraft:birch_log", Integer.MAX_VALUE);

        assertEquals(64 * 36, profile.countItem("minecraft:birch_log"));
    }

    @Test
    void recognizesSurvivalFoodAndWood() {
        NpcProfile profile = new NpcProfile("npc-3", "Berry", -1, 0, 64, 0);
        profile.addItem("minecraft:sweet_berries", 3);
        profile.addItem("minecraft:crimson_stem", 2);

        assertEquals(3, profile.totalFood());
        assertEquals(2, profile.totalLogs());
    }
}
