package dev.shuterok.smartplayers.data;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcDeathLootTest {
    @Test
    void componentBearingInventoryStacksStayInTheOldLifeDeathQueue() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-rich-loot", "Rich Loot", -1, 0, 64, 0);
        ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        pickaxe.setDamageValue(91);
        assertEquals(1, npc.addStack(pickaxe));
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "combat");

        assertTrue(npc.richInventory.isEmpty());
        assertEquals(1, npc.pendingDeathInventoryStacks.size());
        assertEquals(91, npc.pendingDeathInventoryStacks.getFirst().toItemStack().getDamageValue());
        assertTrue(npc.pendingDeathDrops);
    }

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
    void emptyOffscreenDeathDoesNotCreateAnUnnecessaryDropJob() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile npc = new NpcProfile("npc-empty", "Empty", -1, 0, 64, 0);
        data.profiles.put(npc.uuid, npc);

        data.markNpcDead(npc.uuid, "combat");

        assertFalse(npc.pendingDeathDrops);
    }
}
