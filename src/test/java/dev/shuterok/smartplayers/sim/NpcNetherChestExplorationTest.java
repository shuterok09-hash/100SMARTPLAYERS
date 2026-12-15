package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcNetherChestExplorationTest {
    @Test
    void boundsVanillaStructureSearchToNetherMapEnvelope() {
        assertEquals(7, NpcNetherChestExploration.boundedStructureSearchRadius(
                new net.minecraft.core.BlockPos(0, 64, 0)));
        assertEquals(1, NpcNetherChestExploration.boundedStructureSearchRadius(
                new net.minecraft.core.BlockPos(103, 64, 0)));
        assertEquals(0, NpcNetherChestExploration.boundedStructureSearchRadius(
                new net.minecraft.core.BlockPos(119, 64, 0)));
        assertEquals(0, NpcNetherChestExploration.boundedStructureSearchRadius(
                new net.minecraft.core.BlockPos(120, 64, 0)));
        assertEquals(0, NpcNetherChestExploration.boundedStructureSearchRadius(
                new net.minecraft.core.BlockPos(121, 64, 0)));
    }

    @Test
    void structureSweepCoversUniqueLocationsAroundTheFortressOrBastion() {
        assertEquals(25, NpcNetherChestExploration.structureSweepPointCount());
        java.util.Set<String> offsets = new java.util.HashSet<>();
        for (int i = 0; i < NpcNetherChestExploration.structureSweepPointCount(); i++) {
            var offset = NpcNetherChestExploration.structureSweepOffset(i);
            assertNotNull(offset);
            assertTrue(Math.abs(offset.getX()) <= 32);
            assertTrue(Math.abs(offset.getZ()) <= 32);
            assertTrue(offsets.add(offset.getX() + ":" + offset.getZ()));
        }
        assertNull(NpcNetherChestExploration.structureSweepOffset(-1));
        assertNull(NpcNetherChestExploration.structureSweepOffset(25));
    }

    @Test
    void recognizesOnlyVanillaNetherFortressAndBastionLootTables() {
        assertTrue(NpcNetherChestExploration.isNetherStructureLootTable(
                "minecraft:chests/nether_bridge"));
        assertTrue(NpcNetherChestExploration.isNetherStructureLootTable(
                "minecraft:chests/bastion_treasure"));
        assertTrue(NpcNetherChestExploration.isNetherStructureLootTable(
                "minecraft:chests/bastion_hoglin_stable"));
        assertTrue(NpcNetherChestExploration.isNetherStructureLootTable(
                "minecraft:chests/bastion_other"));
        assertFalse(NpcNetherChestExploration.isNetherStructureLootTable(
                "minecraft:chests/simple_dungeon"));
        assertFalse(NpcNetherChestExploration.isNetherStructureLootTable(
                "minecraft:chests/stronghold_corridor"));
        assertFalse(NpcNetherChestExploration.isNetherStructureLootTable(null));
    }
}
