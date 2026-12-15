package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcNetherMobDropsTest {
    @Test
    void blazeRodsFollowVanillaLootingDistributionBoundaries() {
        assertEquals(1, NpcNetherMobDrops.blazeRodsForRoll(0, 0.0F));
        assertEquals(0, NpcNetherMobDrops.blazeRodsForRoll(0, 0.5F));
        assertEquals(0, NpcNetherMobDrops.blazeRodsForRoll(1, 0.249F));
        assertEquals(1, NpcNetherMobDrops.blazeRodsForRoll(1, 0.25F));
        assertEquals(2, NpcNetherMobDrops.blazeRodsForRoll(1, 0.75F));
        assertEquals(0, NpcNetherMobDrops.blazeRodsForRoll(2, 0.16F));
        assertEquals(1, NpcNetherMobDrops.blazeRodsForRoll(2, 0.17F));
        assertEquals(3, NpcNetherMobDrops.blazeRodsForRoll(2, 0.84F));
        assertEquals(0, NpcNetherMobDrops.blazeRodsForRoll(3, 0.12F));
        assertEquals(4, NpcNetherMobDrops.blazeRodsForRoll(3, 0.88F));
    }

    @Test
    void rarePlayerDropsUseVanillaBaseChanceAndLootingBonus() {
        assertEquals(0.025F, NpcNetherMobDrops.rareDropChance(0), 0.00001F);
        assertEquals(0.035F, NpcNetherMobDrops.rareDropChance(1), 0.00001F);
        assertEquals(0.055F, NpcNetherMobDrops.rareDropChance(3), 0.00001F);
        assertEquals(0.055F, NpcNetherMobDrops.rareDropChance(100), 0.00001F);
    }
}
