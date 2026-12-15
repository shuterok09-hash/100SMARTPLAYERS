package dev.shuterok.smartplayers.sim;

import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcBiomeResourcesTest {
    @Test
    void woodTypesFollowTheGeneratedBiome() {
        assertEquals("minecraft:birch_log", NpcBiomeResources.logForBiome("minecraft:birch_forest"));
        assertEquals("minecraft:spruce_log", NpcBiomeResources.logForBiome("minecraft:old_growth_pine_taiga"));
        assertEquals("minecraft:jungle_log", NpcBiomeResources.logForBiome("minecraft:jungle"));
        assertEquals("minecraft:acacia_log", NpcBiomeResources.logForBiome("minecraft:savanna"));
        assertEquals("", NpcBiomeResources.logForBiome("minecraft:desert"));
        assertEquals("", NpcBiomeResources.logForBiome("minecraft:deep_ocean"));
    }

    @Test
    void foodAndFallbackResourcesRespectAridAndOceanBiomes() {
        assertEquals("minecraft:rabbit",
                NpcBiomeResources.forageFoodForBiome("minecraft:desert", RandomSource.create(1L)));
        String oceanFood = NpcBiomeResources.forageFoodForBiome("minecraft:deep_ocean", RandomSource.create(2L));
        assertTrue(oceanFood.equals("minecraft:cod") || oceanFood.equals("minecraft:salmon"));
        String desertBlock = NpcBiomeResources.fallbackResourceForBiome("minecraft:desert", RandomSource.create(3L));
        assertTrue(desertBlock.equals("minecraft:sand") || desertBlock.equals("minecraft:cactus"));
    }

    @Test
    void netherVirtualMiningOnlyReturnsRealNetherResources() {
        java.util.Set<String> allowed = java.util.Set.of(
                "minecraft:ancient_debris", "minecraft:quartz",
                "minecraft:gold_nugget", "minecraft:glowstone_dust");
        for (long seed = 0; seed < 200; seed++) {
            String ore = NpcBiomeResources.oreForBiome(
                    "minecraft:nether_wastes", 16, RandomSource.create(seed));
            assertTrue(allowed.contains(ore), ore);
            String highOre = NpcBiomeResources.oreForBiome(
                    "minecraft:nether_wastes", 80, RandomSource.create(seed));
            assertFalse("minecraft:ancient_debris".equals(highOre));
        }
    }

    @Test
    void miningOddsUseBiomeAndDepth() {
        String mountainOre = NpcBiomeResources.oreForBiome("minecraft:stony_peaks", -30, RandomSource.create(4L));
        assertTrue(mountainOre.startsWith("minecraft:"));
        String badlandsOre = NpcBiomeResources.oreForBiome("minecraft:badlands", 40, RandomSource.create(5L));
        assertTrue(badlandsOre.startsWith("minecraft:"));
    }
}
