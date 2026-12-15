package dev.shuterok.smartplayers.sim;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcLootTableTest {
    @Test
    void diamondOreDropsDiamondItemAndNotOreBlock() {
        Map<String, Integer> drops = NpcLootTable.dropsForBlock(
                "minecraft:deepslate_diamond_ore", RandomSource.create(1L));

        assertEquals(1, drops.get("minecraft:diamond"));
        assertFalse(drops.containsKey("minecraft:deepslate_diamond_ore"));
    }

    @Test
    void ironOreDropsRawIronAndPaysMinerReward() {
        Map<String, Integer> drops = NpcLootTable.dropsForBlock(
                "minecraft:iron_ore", RandomSource.create(2L));

        assertEquals(1, drops.get("minecraft:raw_iron"));
        assertEquals(5L, NpcLootTable.coinReward("minecraft:iron_ore"));
    }

    @Test
    void redstoneAndLapisDropsHaveNormalFortuneFreeRanges() {
        int redstone = NpcLootTable.dropsForBlock(
                "minecraft:redstone_ore", RandomSource.create(3L)).get("minecraft:redstone");
        int lapis = NpcLootTable.dropsForBlock(
                "minecraft:lapis_ore", RandomSource.create(4L)).get("minecraft:lapis_lazuli");

        assertTrue(redstone >= 4 && redstone <= 5);
        assertTrue(lapis >= 4 && lapis <= 9);
    }

    @Test
    void nonOreBlocksReturnTheirOwnItem() {
        assertEquals(Map.of("minecraft:oak_log", 1),
                NpcLootTable.dropsForBlock("minecraft:oak_log", RandomSource.create(5L)));
    }
    @Test
    void ordinaryStoneMiningProducesCobblestone() {
        assertEquals(Map.of("minecraft:cobblestone", 1),
                NpcLootTable.dropsForBlock("minecraft:stone", RandomSource.create(17L)));
    }

}
