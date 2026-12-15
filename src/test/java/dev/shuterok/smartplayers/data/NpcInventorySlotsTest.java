package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcInventorySlotsTest {
    @Test
    void stackableResourcesFillThirtySixSlotsAndNoMore() {
        NpcProfile profile = new NpcProfile("slots-logs", "Logs", -1, 0, 64, 0);

        profile.addItem("minecraft:oak_log", 64 * 36);
        assertEquals(64 * 36, profile.countItem("minecraft:oak_log"));
        assertEquals(36, profile.usedInventorySlots());
        assertFalse(profile.hasFreeInventorySlot());

        profile.addItem("minecraft:oak_log", 1);
        assertEquals(64 * 36, profile.countItem("minecraft:oak_log"));
    }

    @Test
    void partialStackSpaceRemainsUsableWhenAllThirtySixSlotsAreOccupied() {
        NpcProfile profile = new NpcProfile("slots-partial", "Partial", -1, 0, 64, 0);
        profile.addItem("minecraft:oak_log", 64 * 35 + 63);

        assertEquals(36, profile.usedInventorySlots());
        assertFalse(profile.hasFreeInventorySlot());
        assertTrue(profile.hasInventorySpace());
        assertEquals(1, profile.inventoryRoomForItem("minecraft:oak_log"));
    }

    @Test
    void nonStackableToolsAndSixteenStackItemsUseTheirVanillaSlotLimits() {
        NpcProfile tools = new NpcProfile("slots-tools", "Tools", -1, 0, 64, 0);
        tools.addItem("minecraft:diamond_pickaxe", 40);
        assertEquals(36, tools.countItem("minecraft:diamond_pickaxe"));
        assertEquals(36, tools.usedInventorySlots());

        NpcProfile pearls = new NpcProfile("slots-pearls", "Pearls", -1, 0, 64, 0);
        pearls.addItem("minecraft:ender_pearl", 600);
        assertEquals(16 * 36, pearls.countItem("minecraft:ender_pearl"));
        assertEquals(36, pearls.usedInventorySlots());
    }

    @Test
    void soupBottlesAndContainerItemsUseTheirVanillaStackLimits() {
        assertEquals(1, NpcProfile.stackLimitForItemId("minecraft:mushroom_stew"));
        assertEquals(1, NpcProfile.stackLimitForItemId("minecraft:beetroot_soup"));
        assertEquals(16, NpcProfile.stackLimitForItemId("minecraft:honey_bottle"));
        assertEquals(64, NpcProfile.stackLimitForItemId("minecraft:bowl"));

        NpcProfile profile = new NpcProfile("slots-soup", "Soup", -1, 0, 64, 0);
        profile.addItem("minecraft:mushroom_stew", 40);
        assertEquals(36, profile.countItem("minecraft:mushroom_stew"));
        assertEquals(36, profile.usedInventorySlots());
    }

    @Test
    void combinedHarvestChecksDoNotDoubleCountTheLastFreeInventorySlot() {
        NpcProfile profile = new NpcProfile("slots-combined", "Combined", -1, 0, 64, 0);
        profile.addItem("minecraft:oak_log", 64 * 35);

        assertEquals(35, profile.usedInventorySlots());
        assertTrue(profile.canAddItem("minecraft:diamond", 1));
        assertTrue(profile.canAddItem("minecraft:raw_iron", 1));
        assertFalse(profile.canAddItems(java.util.Map.of(
                "minecraft:diamond", 1,
                "minecraft:raw_iron", 1)));
        assertEquals(35, profile.usedInventorySlots());
    }

    @Test
    void aggregateCapacityTreatsCorruptNullCountsAsEmptySlots() {
        NpcProfile profile = new NpcProfile("slots-null-count", "Null", -1, 0, 64, 0);
        profile.inventory.put("minecraft:diamond", null);

        assertTrue(profile.canAddItems(java.util.Map.of("minecraft:diamond", 1)));
        assertEquals(0, profile.usedInventorySlots());
    }

    @Test
    void richStacksOccupySlotsAndTakingItemsFreesSlots() {
        NpcProfile profile = new NpcProfile("slots-rich", "Rich", -1, 0, 64, 0);
        profile.addItem("minecraft:diamond_pickaxe", 35);
        profile.richInventory.add(new NpcStoredStack("minecraft:bow", 1, "", 9));

        assertEquals(36, profile.usedInventorySlots());
        assertFalse(profile.hasFreeInventorySlot());
        assertTrue(profile.takeItem("minecraft:diamond_pickaxe", 1));
        assertEquals(35, profile.usedInventorySlots());
        assertTrue(profile.hasFreeInventorySlot());
        assertEquals(1, profile.countItem("minecraft:bow"));
    }
}
