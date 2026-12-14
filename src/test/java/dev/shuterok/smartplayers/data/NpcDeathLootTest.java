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
    void emptyOffscreenDeathDoesNotCreateAnUnnecessaryDropJob() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-empty", "Empty", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "combat");

        assertFalse(npc.pendingDeathDrops);
    }
}
