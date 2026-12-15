package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcResourceLedgerTest {
    @Test
    void npcsInTheSameBiomeRegionShareFiniteWoodAndOtherRegionsDoNot() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile first = new NpcProfile("a", "A", -1, 10, 64, 10);
        first.biomeId = "minecraft:forest";
        NpcProfile neighbor = new NpcProfile("b", "B", -1, 30, 64, 20);
        neighbor.biomeId = "minecraft:forest";

        for (int i = 0; i < 8; i++) {
            assertTrue(NpcResourceLedger.harvest(data, first, "wood", 8, 100));
        }
        assertFalse(NpcResourceLedger.harvest(data, neighbor, "wood", 1, 101));
        assertEquals(0, NpcResourceLedger.available(data, neighbor, "wood", 101));

        neighbor.x = 80;
        assertTrue(NpcResourceLedger.harvest(data, neighbor, "wood", 1, 101));
    }


    @Test
    void physicalBlockHarvestsDebitTheSamePoolsUsedByOffscreenNpcs() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile liveHarvester = new NpcProfile("live", "Live", -1, 10, 64, 10);
        liveHarvester.biomeId = "minecraft:forest";
        NpcProfile offscreenNeighbor = new NpcProfile("virtual", "Virtual", -1, 30, 64, 20);
        offscreenNeighbor.biomeId = "minecraft:forest";

        assertEquals(64, NpcResourceLedger.available(data, offscreenNeighbor, "wood", 100L));
        NpcResourceLedger.recordPhysicalBlockHarvest(data, liveHarvester, "minecraft:oak_log", 100L);
        assertEquals(63, NpcResourceLedger.available(data, offscreenNeighbor, "wood", 100L));
        assertTrue(NpcResourceLedger.harvest(data, offscreenNeighbor, "wood", 63, 101L));
        assertEquals(0, NpcResourceLedger.available(data, liveHarvester, "wood", 101L));

        // Physical mining shares the ore and stone pools too, not only the wood pool.
        NpcResourceLedger.recordPhysicalBlockHarvest(data, liveHarvester,
                "minecraft:deepslate_diamond_ore", 200L);
        NpcResourceLedger.recordPhysicalBlockHarvest(data, liveHarvester, "minecraft:stone", 200L);
        assertEquals(19, NpcResourceLedger.available(data, offscreenNeighbor, "ore", 200L));
        assertEquals(39, NpcResourceLedger.available(data, offscreenNeighbor, "stone", 200L));
        assertEquals(NpcBiomeResources.resourceCapacity("minecraft:forest", "food"),
                NpcResourceLedger.available(data, offscreenNeighbor, "food", 200L),
                "debiting stone and ore must not consume the food pool");
    }

    @Test
    void physicalHarvestDebitSaturatesWithoutBlockingRealWorldDrops() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("overdrawn", "Overdrawn", -1, 0, 64, 0);
        profile.biomeId = "minecraft:forest";

        NpcResourceLedger.recordPhysicalHarvest(data, profile, "wood", 90, 100L);
        assertEquals(0, NpcResourceLedger.available(data, profile, "wood", 100L));
        // A real block can still be harvested; the abstract pool remains at zero.
        NpcResourceLedger.recordPhysicalBlockHarvest(data, profile, "minecraft:oak_log", 101L);
        assertEquals(0, NpcResourceLedger.available(data, profile, "wood", 101L));
        assertFalse(NpcResourceLedger.harvest(data, profile, "wood", 1, 101L));
    }

    @Test
    void resourceRegrowthSaturatesInsteadOfOverflowingAfterAnExtremeOfflinePeriod() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("long-offline", "Long Offline", -1, 0, 64, 0);
        profile.biomeId = "minecraft:forest";

        assertTrue(NpcResourceLedger.harvest(data, profile, "wood", 64, 100L));
        assertEquals(0, NpcResourceLedger.available(data, profile, "wood", 101L));
        assertEquals(64, NpcResourceLedger.available(data, profile, "wood", Long.MAX_VALUE));
        assertTrue(NpcResourceLedger.harvest(data, profile, "wood", 64, Long.MAX_VALUE));
        assertEquals(0, NpcResourceLedger.available(data, profile, "wood", Long.MAX_VALUE));
    }

    @Test
    void depletedResourcesRegrowGraduallyAndRespectBiomeAvailability() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("a", "A", -1, 0, 64, 0);
        profile.biomeId = "minecraft:desert";

        for (int i = 0; i < 5; i++) {
            assertTrue(NpcResourceLedger.harvest(data, profile, "food", 2, 100));
        }
        assertFalse(NpcResourceLedger.harvest(data, profile, "food", 1, 101));
        assertTrue(NpcResourceLedger.harvest(data, profile, "food", 1, 6_100));
        assertFalse(NpcResourceLedger.harvest(data, profile, "wool", 1, 6_100));
    }
}
