package dev.shuterok.smartplayers.economy;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MiningRewardsTest {
    @Test
    void naturalLogsAndStonePaySmallRewards() {
        assertEquals(1L, MiningRewards.coinsForBlock("minecraft:oak_log"));
        assertEquals(1L, MiningRewards.coinsForBlock("minecraft:deepslate"));
        assertTrue(MiningRewards.isRewardable("minecraft:stone"));
    }

    @Test
    void rareOresPayMoreThanCommonBlocks() {
        assertEquals(2L, MiningRewards.coinsForBlock("minecraft:coal_ore"));
        assertEquals(5L, MiningRewards.coinsForBlock("minecraft:iron_ore"));
        assertEquals(20L, MiningRewards.coinsForBlock("minecraft:diamond_ore"));
        assertEquals(30L, MiningRewards.coinsForBlock("minecraft:ancient_debris"));
    }

    @Test
    void ordinaryDirtAndUnlistedBlocksDoNotPay() {
        assertEquals(0L, MiningRewards.coinsForBlock("minecraft:dirt"));
        assertEquals(0L, MiningRewards.coinsForBlock("minecraft:oak_planks"));
        assertFalse(MiningRewards.isRewardable("minecraft:dirt"));
    }
}
