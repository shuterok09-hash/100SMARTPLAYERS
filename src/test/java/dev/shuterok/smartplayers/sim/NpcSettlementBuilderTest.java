package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcSettlementBuilderTest {
    @Test
    void eachProfessionGetsItsOwnWorkplaceBeforeTheSharedWarehouse() {
        assertEquals("farmstead", nextFor("farmer"));
        assertEquals("sawmill", nextFor("lumberjack"));
        assertEquals("smithy", nextFor("miner"));
        assertEquals("workshop", nextFor("builder"));
        assertEquals("stable", nextFor("hunter"));
        assertEquals("market", nextFor("trader"));
    }

    private static String nextFor(String profession) {
        NpcProfile profile = new NpcProfile("facility-" + profession, "Facility NPC", -1, 0, 64, 0);
        profile.homeBuilt = true;
        profile.homeTier = NpcHouseBuilder.MAX_TIER;
        profile.profession = profession;
        return NpcSettlementBuilder.nextDesiredFacilityId(profile);
    }

    @Test
    void virtualWorkplacePlanConsumesItsMaterialsAndWaitsForNaturalChunkLoading() {
        NpcProfile farmer = new NpcProfile("virtual-farm", "Farmer", -1, 10, 64, 10);
        farmer.homeBuilt = true;
        farmer.homeTier = NpcHouseBuilder.MAX_TIER;
        farmer.profession = "farmer";
        farmer.homeX = 10;
        farmer.homeY = 64;
        farmer.homeZ = 10;
        farmer.addItem("minecraft:oak_log", 12);
        farmer.addItem("minecraft:cobblestone", 16);

        assertEquals("farmstead", NpcSettlementBuilder.nextFacilityId(farmer));
        assertTrue(NpcSettlementBuilder.planNextVirtual(farmer));
        assertEquals(0, farmer.totalLogs());
        assertEquals(0, NpcHouseBuilder.totalStone(farmer));
        assertTrue(farmer.structureSites.get("farmstead").startsWith("pending|"));
        assertEquals("", NpcSettlementBuilder.nextDesiredFacilityId(farmer),
                "an already-paid pending building must not be planned or charged twice");
    }

    @Test
    void enchantingHallIsAnEndgameProjectAndRequiresItsActualRareSupplies() {
        NpcProfile builder = new NpcProfile("library-builder", "Librarian", -1, 0, 64, 0);
        builder.homeBuilt = true;
        builder.homeTier = NpcHouseBuilder.MAX_TIER;
        builder.profession = "builder";
        builder.structureSites.put("workshop", "built|20|64|20");
        builder.structureSites.put("warehouse", "built|30|64|20");
        builder.structureSites.put("smithy", "built|40|64|20");
        builder.addItem("minecraft:oak_log", 24);
        builder.addItem("minecraft:stone", 48);
        builder.addItem("minecraft:bookshelf", 15);
        builder.addItem("minecraft:enchanting_table", 1);
        builder.addItem("minecraft:diamond", 2);
        builder.addItem("minecraft:obsidian", 4);

        assertEquals("enchanting_hall", NpcSettlementBuilder.nextDesiredFacilityId(builder));
        assertTrue(NpcSettlementBuilder.canAfford(builder, "enchanting_hall"));
        assertFalse(NpcSettlementBuilder.canAfford(
                new NpcProfile("poor-library", "Poor", -1, 0, 64, 0), "enchanting_hall"));
    }

    @Test
    void everyProfessionGetsTheSharedEnchantingHallAfterItsWarehouse() {
        for (String profession : new String[]{"farmer", "lumberjack", "miner", "hunter", "trader", "builder"}) {
            NpcProfile profile = new NpcProfile("hall-" + profession, "Hall", -1, 0, 64, 0);
            profile.homeBuilt = true;
            profile.homeTier = NpcHouseBuilder.MAX_TIER;
            profile.profession = profession;
            profile.structureSites.put(
                    NpcSettlementBuilder.primaryFacilityId(profile), "built|10|64|10");
            assertEquals("warehouse", NpcSettlementBuilder.nextDesiredFacilityId(profile));
            profile.structureSites.put("warehouse", "built|20|64|20");
            profile.structureSites.put("smithy", "built|30|64|20");
            assertEquals("enchanting_hall", NpcSettlementBuilder.nextDesiredFacilityId(profile));
        }
    }

    @Test
    void hallTimberAndStoneAreReservedOnlyAfterItsRareSuppliesAreSecured() {
        NpcProfile builder = new NpcProfile("hall-reserve", "Builder", -1, 0, 64, 0);
        builder.homeBuilt = true;
        builder.homeTier = NpcHouseBuilder.MAX_TIER;
        builder.profession = "builder";
        builder.structureSites.put("workshop", "built|20|64|20");
        builder.structureSites.put("warehouse", "built|30|64|20");
        builder.structureSites.put("smithy", "built|40|64|20");
        builder.addItem("minecraft:oak_log", 24);
        builder.addItem("minecraft:stone", 48);

        assertEquals(0, NpcSettlementBuilder.requiredLogsForNext(builder));
        assertEquals(0, NpcSettlementBuilder.requiredStoneForNext(builder));
        builder.addItem("minecraft:bookshelf", 15);
        builder.addItem("minecraft:enchanting_table", 1);
        builder.addItem("minecraft:diamond", 2);
        builder.addItem("minecraft:obsidian", 4);

        assertTrue(NpcSettlementBuilder.hasEnchantingSpecialSupplies(builder));
        assertEquals(24, NpcSettlementBuilder.requiredLogsForNext(builder));
        assertEquals(48, NpcSettlementBuilder.requiredStoneForNext(builder));
    }

    @Test
    void noWorkplaceAppearsBeforeTheHomeOrWithoutRealConstructionMaterials() {
        NpcProfile homeless = new NpcProfile("homeless", "Homeless", -1, 0, 64, 0);
        homeless.profession = "builder";
        homeless.addItem("minecraft:oak_log", 19);
        homeless.addItem("minecraft:cobblestone", 64);
        assertEquals("", NpcSettlementBuilder.nextDesiredFacilityId(homeless));
        assertFalse(NpcSettlementBuilder.planNextVirtual(homeless));

        homeless.homeBuilt = true;
        homeless.homeTier = NpcHouseBuilder.MAX_TIER;
        assertEquals("workshop", NpcSettlementBuilder.nextDesiredFacilityId(homeless));
        assertFalse(NpcSettlementBuilder.planNextVirtual(homeless));
        assertEquals(19, homeless.totalLogs());
        assertEquals(64, NpcHouseBuilder.totalStone(homeless));
    }
}
