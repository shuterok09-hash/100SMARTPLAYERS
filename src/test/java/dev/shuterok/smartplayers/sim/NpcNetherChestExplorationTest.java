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
