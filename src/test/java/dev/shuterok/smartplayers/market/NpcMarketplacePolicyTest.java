package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcMarketplacePolicyTest {
    @Test
    void unbuiltNpcKeepsFourteenLogsForItsStarterHut() {
        NpcProfile npc = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        npc.homeBuilt = false;

        assertEquals(14, NpcMarketplace.reserveFor(npc, "minecraft:oak_log", 20));
    }

    @Test
    void builtNpcKeepsWoodForItsFirstToolAndLaterStickCrafting() {
        NpcProfile npc = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        npc.homeBuilt = true;
        npc.homeTier = 4; // No more house upgrades are pending.
        npc.profession = "farmer";
        npc.structureSites.put("farmstead", "built|20|64|20");
        npc.structureSites.put("warehouse", "built|30|64|20");
        npc.structureSites.put("smithy", "built|40|64|20");
        assertEquals(2, NpcMarketplace.reserveFor(npc, "minecraft:oak_log", 8));

        npc.equippedTool = "minecraft:wooden_axe";
        assertEquals(1, NpcMarketplace.reserveFor(npc, "minecraft:oak_log", 8));
    }

    @Test
    void lowFoodReserveGrowsWhenNpcIsVeryHungry() {
        NpcProfile npc = new NpcProfile("farmer", "Farmer", -1, 0, 64, 0);
        npc.hunger = 75;
        assertEquals(3, NpcMarketplace.reserveFor(npc, "minecraft:bread", 12));

        npc.hunger = 20;
        assertEquals(5, NpcMarketplace.reserveFor(npc, "minecraft:bread", 12));
    }

    @Test
    void craftingMaterialsAreReservedInsteadOfBeingListedAsSurplus() {
        NpcProfile npc = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        assertEquals(2, NpcMarketplace.reserveFor(npc, "minecraft:stick", 10));
        assertEquals(8, NpcMarketplace.reserveFor(npc, "minecraft:iron_ingot", 20));
        assertEquals(4, NpcMarketplace.reserveFor(npc, "minecraft:diamond", 10));
        assertEquals(8, NpcMarketplace.reserveFor(npc, "minecraft:leather", 20));
        assertEquals(1, NpcMarketplace.reserveFor(npc, "minecraft:netherite_ingot", 5));
    }

    @Test
    void toolMarketTargetsTheNextMissingUpgradeMaterial() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:wooden_pickaxe";
        assertEquals("minecraft:cobblestone", NpcMarketplace.nextToolIngredient(miner));

        miner.addItem("minecraft:diamond", 3);
        assertEquals("", NpcMarketplace.nextToolIngredient(miner));

        miner.takeItem("minecraft:diamond", 3);
        miner.addItem("minecraft:iron_ingot", 3);
        assertEquals("", NpcMarketplace.nextToolIngredient(miner));
    }

    @Test
    void armorMarketDoesNotBuyMaterialsWhenACompleteHigherTierRecipeExists() {
        NpcProfile npc = new NpcProfile("armorer", "Armorer", -1, 0, 64, 0);
        npc.addItem("minecraft:iron_ingot", 24);

        assertEquals("", NpcMarketplace.nextArmorIngredient(npc));
    }

    @Test
    void armorMarketCompletesTheBestPartiallyAvailableRecipe() {
        NpcProfile npc = new NpcProfile("armorer", "Armorer", -1, 0, 64, 0);
        npc.addItem("minecraft:iron_ingot", 4);

        assertEquals("minecraft:iron_ingot", NpcMarketplace.nextArmorIngredient(npc));
        assertEquals(1, NpcMarketplace.nextArmorIngredientCount(npc, "minecraft:iron_ingot"));

        npc.takeItem("minecraft:iron_ingot", 4);
        npc.addItem("minecraft:diamond", 3);
        assertEquals("minecraft:diamond", NpcMarketplace.nextArmorIngredient(npc));
        assertEquals(2, NpcMarketplace.nextArmorIngredientCount(npc, "minecraft:diamond"));
    }

    @Test
    void armorMarketCompletesTheNextSlotWithTheSameHighTierMaterial() {
        NpcProfile npc = new NpcProfile("armorer", "Armorer", -1, 0, 64, 0);
        npc.addItem("minecraft:diamond", 5);

        assertEquals("minecraft:diamond", NpcMarketplace.nextArmorIngredient(npc));
        assertEquals(3, NpcMarketplace.nextArmorIngredientCount(npc, "minecraft:diamond"));
    }

    @Test
    void surplusBeyondReserveCanStillBeListed() {
        NpcProfile npc = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        assertEquals(8, NpcMarketplace.reserveFor(npc, "minecraft:iron_ingot", 20));
        assertEquals(12, 20 - NpcMarketplace.reserveFor(npc, "minecraft:iron_ingot", 20));
    }

    @Test
    void lowDemandGoodsNeedRealBulkAndDoNotCreateTinyLots() {
        NpcProfile npc = new NpcProfile("trader", "Trader", -1, 0, 64, 0);
        assertEquals(0, NpcMarketplace.listingCountFor(npc, "minecraft:gravel", 10));
        assertEquals(0, NpcMarketplace.listingCountFor(npc, "minecraft:kelp", 10));
        assertEquals(32, NpcMarketplace.listingCountFor(npc, "minecraft:gravel", 64));
    }

    @Test
    void enchantingMaterialsCanBeListedAndAreReservedForTheSharedHall() {
        NpcProfile builder = new NpcProfile("market-hall", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.homeBuilt = true;
        builder.homeTier = 4;
        builder.structureSites.put("workshop", "built|10|64|10");
        builder.structureSites.put("warehouse", "built|20|64|20");
        builder.structureSites.put("smithy", "built|25|64|20");

        assertEquals(1, NpcMarketplace.minimumLotSize("minecraft:bookshelf"));
        assertEquals(1, NpcMarketplace.minimumLotSize("minecraft:enchanting_table"));
        assertEquals(1, NpcMarketplace.minimumLotSize("minecraft:lapis_lazuli"));
        assertEquals(15, NpcMarketplace.reserveFor(builder, "minecraft:bookshelf", 20));
        assertEquals(1, NpcMarketplace.reserveFor(builder, "minecraft:enchanting_table", 1));
        assertEquals(2, NpcMarketplace.reserveFor(builder, "minecraft:diamond", 5));
        assertEquals(4, NpcMarketplace.reserveFor(builder, "minecraft:obsidian", 8));
        assertEquals(0, NpcMarketplace.reserveFor(builder, "minecraft:lapis_lazuli", 5));
    }

    @Test
    void usefulAndRareGoodsCanBeListedAsSoonAsSurplusExists() {
        NpcProfile npc = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        npc.homeBuilt = true;
        npc.homeTier = 4; // Fully upgraded NPCs can list wood beyond tool/survival reserves.
        npc.profession = "farmer";
        npc.structureSites.put("farmstead", "built|20|64|20");
        npc.structureSites.put("warehouse", "built|30|64|20");
        npc.structureSites.put("smithy", "built|40|64|20");
        assertTrue(NpcMarketplace.listingCountFor(npc, "minecraft:oak_log", 20) >= 16);
        assertEquals(1, NpcMarketplace.listingCountFor(npc, "minecraft:diamond", 5));
        assertEquals(0, NpcMarketplace.listingCountFor(npc, "minecraft:unknown_item", 64));
    }

    @Test
    void marketPreservesMaterialsNeededForTheNextHouseTier() {
        NpcProfile npc = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        npc.homeBuilt = true;
        npc.homeTier = 1;
        npc.virtualHomePending = true; // Keep resources for the next tier while a paid virtual build waits.
        npc.addItem("minecraft:oak_log", 32);
        npc.addItem("minecraft:cobblestone", 16);
        npc.addItem("minecraft:stone", 8);

        assertEquals(32, NpcMarketplace.reserveFor(npc, "minecraft:oak_log", 32));
        assertEquals(16, NpcMarketplace.reserveFor(npc, "minecraft:cobblestone", 16));
        assertEquals(8, NpcMarketplace.reserveFor(npc, "minecraft:stone", 8));
        assertEquals(0, NpcMarketplace.listingCountFor(npc, "minecraft:oak_log", 32));
        assertEquals(0, NpcMarketplace.listingCountFor(npc, "minecraft:cobblestone", 16));
    }

    @Test
    void marketplaceCanSellOnlyTheStoneAndWoodSurplusBeyondTheHouseReserve() {
        NpcProfile npc = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        npc.homeBuilt = true;
        npc.homeTier = 1;
        npc.addItem("minecraft:oak_log", 64);
        npc.addItem("minecraft:cobblestone", 56);
        npc.addItem("minecraft:stone", 8);

        assertEquals(32, NpcMarketplace.listingCountFor(npc, "minecraft:oak_log", 64));
        assertEquals(32, NpcMarketplace.listingCountFor(npc, "minecraft:cobblestone", 56));
        assertEquals(2, NpcMarketplace.reserveFor(npc, "minecraft:stone", 8),
                "other stone types already cover the house budget, so only the safety reserve remains");
    }

    @Test
    void minerKeepsCobblestoneForToolCraftingAfterHouseReservesAreMet() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.homeBuilt = true;
        miner.homeTier = 4;
        miner.equippedTool = "minecraft:wooden_pickaxe";
        miner.structureSites.put("smithy", "built|20|64|20");
        miner.structureSites.put("warehouse", "built|30|64|20");

        assertEquals(3, NpcMarketplace.reserveFor(miner, "minecraft:cobblestone", 20));
    }
    @Test
    void marketKeepsTheMaterialsForTheNextProfessionBuilding() {
        NpcProfile farmer = new NpcProfile("farmer-market", "Farmer", -1, 0, 64, 0);
        farmer.profession = "farmer";
        farmer.homeBuilt = true;
        farmer.homeTier = NpcHouseBuilder.MAX_TIER;
        farmer.addItem("minecraft:oak_log", 32);
        farmer.addItem("minecraft:cobblestone", 32);

        assertEquals(12, NpcMarketplace.reserveFor(farmer, "minecraft:oak_log", 32));
        assertEquals(16, NpcMarketplace.reserveFor(farmer, "minecraft:cobblestone", 32));
        assertEquals(20, NpcMarketplace.listingCountFor(farmer, "minecraft:oak_log", 32));
        assertEquals(0, NpcMarketplace.listingCountFor(farmer, "minecraft:cobblestone", 32),
                "stone only sells in bulk, so the reserved remainder is not a small lot");
    }

    @Test
    void warehouseMaterialsAreReservedAfterTheProfessionWorkplaceIsBuilt() {
        NpcProfile miner = new NpcProfile("miner-warehouse", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.homeBuilt = true;
        miner.homeTier = NpcHouseBuilder.MAX_TIER;
        miner.structureSites.put("smithy", "built|20|64|20");
        miner.addItem("minecraft:spruce_log", 24);
        miner.addItem("minecraft:cobblestone", 40);

        assertEquals("warehouse", NpcSettlementBuilder.nextDesiredFacilityId(miner));
        assertEquals(20, NpcMarketplace.reserveFor(miner, "minecraft:spruce_log", 24));
        assertEquals(32, NpcMarketplace.reserveFor(miner, "minecraft:cobblestone", 40));
        assertEquals(0, NpcMarketplace.listingCountFor(miner, "minecraft:spruce_log", 24));
    }

}
