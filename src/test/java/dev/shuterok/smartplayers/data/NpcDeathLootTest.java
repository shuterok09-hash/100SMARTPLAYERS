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
        assertEquals(3, npc.countItem("minecraft:diamond"));
        assertEquals("minecraft:iron_pickaxe", npc.equippedTool);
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
