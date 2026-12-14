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
    void repeatedLargeAddsCannotOverflowInventoryCounts() {
        NpcProfile profile = new NpcProfile("npc-overflow", "Stack", -1, 0, 64, 0);
        profile.addItem("minecraft:oak_log", Integer.MAX_VALUE);
        profile.addItem("minecraft:oak_log", Integer.MAX_VALUE);

        assertEquals(64 * 36, profile.countItem("minecraft:oak_log"));
    }

    @Test
    void recognizesSurvivalFoodAndWood() {
        NpcProfile profile = new NpcProfile("npc-3", "Berry", -1, 0, 64, 0);
        profile.addItem("minecraft:sweet_berries", 3);
        profile.addItem("minecraft:crimson_stem", 2);
        profile.addItem("minecraft:beef", 1);

        assertEquals(4, profile.totalFood());
        assertEquals(2, profile.totalLogs());
        assertTrue(NpcProfile.isFood("minecraft:cooked_beef"));
        assertFalse(NpcProfile.isFood("minecraft:stone"));
    }



    @Test
    void wheatCanBeCraftedIntoBreadForNpcHunger() {
        NpcProfile profile = new NpcProfile("npc-baker", "Baker", -1, 0, 64, 0);
        profile.addItem("minecraft:wheat", 2);
        assertFalse(profile.craftBreadFromWheat());
        assertEquals(2, profile.countItem("minecraft:wheat"));
        assertEquals(0, profile.countItem("minecraft:bread"));

        profile.addItem("minecraft:wheat", 1);
        assertTrue(profile.craftBreadFromWheat());
        assertEquals(0, profile.countItem("minecraft:wheat"));
        assertEquals(1, profile.countItem("minecraft:bread"));
        assertTrue(NpcProfile.isFood("minecraft:bread"));
    }

    @Test
    void currencyAdditionSaturatesInsteadOfOverflowing() {
        long maximum = Long.MAX_VALUE / 2L;
        assertEquals(maximum,
                SmartPlayersSavedData.saturatingAdd(maximum - 1L, Long.MAX_VALUE, maximum));
        assertEquals(10L, SmartPlayersSavedData.saturatingAdd(7L, 3L, maximum));
        assertEquals(7L, SmartPlayersSavedData.saturatingAdd(7L, -5L, maximum));
    }

    @Test
    void professionsAndPersistentCommandDefaultsAreValid() {
        NpcProfile profile = new NpcProfile("npc-4", "Worker", 1, 0, 64, 0);

        assertTrue(NpcProfile.isProfession("lumberjack"));
        assertTrue(NpcProfile.isProfession("miner"));
        assertTrue(NpcProfile.isProfession("farmer"));
        assertTrue(NpcProfile.isProfession("hunter"));
        assertTrue(NpcProfile.isProfession("builder"));
        assertTrue(NpcProfile.isProfession("trader"));
        assertFalse(NpcProfile.isProfession("wanderer"));
        assertEquals("autonomous", profile.commandMode);
        assertEquals("", profile.equippedTool);
    }
}
