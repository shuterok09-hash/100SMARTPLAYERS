package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcNetherChestExplorationTest {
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
