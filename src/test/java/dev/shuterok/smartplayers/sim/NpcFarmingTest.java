package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcFarmingTest {
    @Test
    void vanillaSeedItemsMapToTheMatchingCropBlocks() {
        assertEquals("minecraft:wheat", NpcFarming.cropBlockForSeed("minecraft:wheat_seeds"));
        assertEquals("minecraft:beetroots", NpcFarming.cropBlockForSeed("minecraft:beetroot_seeds"));
        assertEquals("minecraft:carrots", NpcFarming.cropBlockForSeed("minecraft:carrot"));
        assertEquals("minecraft:potatoes", NpcFarming.cropBlockForSeed("minecraft:potato"));
    }

    @Test
    void unrelatedItemsCannotBePlanted() {
        assertEquals("", NpcFarming.cropBlockForSeed("minecraft:bread"));
        assertEquals("", NpcFarming.cropBlockForSeed("minecraft:diamond"));
        assertEquals("", NpcFarming.cropBlockForSeed(null));
    }
}
