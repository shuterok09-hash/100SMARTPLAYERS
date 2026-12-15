package dev.shuterok.smartplayers.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcDeathLootTest {
    @Test
    void offscreenDeathQueuesInventoryAndEquipmentForLaterWorldDrop() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-loot", "Loot", -1, 0, 64, 0);
        npc.addItem("minecraft:diamond", 3);
        npc.equippedTool = "minecraft:iron_pickaxe";
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "starvation");

        assertFalse(npc.alive);
        assertTrue(npc.pendingDeathDrops);
        assertEquals(3, npc.pendingDeathInventory.get("minecraft:diamond"));
        assertEquals("minecraft:iron_pickaxe", npc.pendingDeathTool);
        assertTrue(npc.inventory.isEmpty(), "dead-life items must be detached from the next-life inventory");
        assertTrue(npc.equippedTool.isBlank(), "dead-life tools must be detached before respawn");
        assertEquals(1_200L, npc.respawnAtTick);
    }

    @Test
    void componentBearingEquippedArmorIsDetachedIntoTheOldLifeDropQueue() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-rich-armor", "Armor", -1, 0, 64, 0);
        npc.helmet = "minecraft:diamond_helmet";
        npc.helmetDamage = 44;
        String expectedData = "preserved-component-payload";
        npc.helmetData = expectedData;
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "combat");

        assertTrue(npc.pendingDeathDrops);
        assertEquals("minecraft:diamond_helmet", npc.pendingDeathHelmet);
        assertEquals(44, npc.pendingDeathHelmetDamage);
        assertEquals(expectedData, npc.pendingDeathHelmetData);
        assertTrue(npc.helmetData.isBlank());
        assertTrue(npc.helmet.isBlank());
    }

    @Test
    void legacyDeadNpcMigrationPreservesItsLastSavedCoordinatesEvenWithoutDrops() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-legacy-dead", "Legacy", -1, 123, 67, -45);
        npc.alive = false;
        npc.health = 0;
        npc.deaths = 1;
        data.profiles.put(npc.uuid, npc);

        data.repairIndexes();

        assertEquals(123, npc.deathX);
        assertEquals(67, npc.deathY);
        assertEquals(-45, npc.deathZ);
        assertTrue(npc.deathPositionSaved);
        assertTrue(npc.respawnAtTick > 0L);
        assertFalse(npc.pendingDeathDrops);
    }

    @Test
    void deathSnapshotKeepsTheDimensionOfItsOldLifeLoot() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-nether-death", "Nether", -1, 0, 64, 0);
        npc.dimensionId = "minecraft:the_nether";
        npc.addItem("minecraft:diamond", 1);
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "lava", 500L);

        assertEquals("minecraft:the_nether", npc.deathDimensionId);
        assertEquals("minecraft:the_nether", npc.dimensionId);
        assertEquals(1, npc.pendingDeathInventory.get("minecraft:diamond"));
    }

    @Test
    void emptyOffscreenDeathDoesNotCreateAnUnnecessaryDropJob() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-empty", "Empty", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "combat");

        assertFalse(npc.pendingDeathDrops);
    }
}
