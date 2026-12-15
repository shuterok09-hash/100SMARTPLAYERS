package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcMarketDemandTest {
    @Test
    void diamondIsUsefulBeforeItBecomesTheImmediateNextRecipe() {
        NpcProfile miner = new NpcProfile("buyer", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:wooden_pickaxe";

        assertEquals("minecraft:cobblestone", NpcMarketplace.nextToolIngredient(miner));
        assertTrue(NpcMarketDemand.wantedQuantity(miner, "minecraft:diamond") > 0);
    }

    @Test
    void bargainThresholdRejectsNormalAndOverpricedListings() {
        assertTrue(NpcMarketDemand.isBargain(1L, 1, 20));
        assertTrue(NpcMarketDemand.isBargain(10L, 1, 20));
        assertFalse(NpcMarketDemand.isBargain(11L, 1, 20));
        assertFalse(NpcMarketDemand.isBargain(0L, 1, 20));
    }

    @Test
    void buyerKeepsItsMinimumCashReserveForSurvivalAndOtherNeeds() {
        assertEquals(0L, NpcMarketDemand.spendableBudget(5L));
        assertEquals(1L, NpcMarketDemand.spendableBudget(6L));
        assertEquals(10L, NpcMarketDemand.spendableBudget(30L));
        assertEquals(33L, NpcMarketDemand.spendableBudget(100L));
    }

    @Test
    void purchaseRequiresEnoughRoomForTheWholeStack() {
        assertTrue(NpcMarketDemand.canStore(2_303, 1));
        assertEquals(2_304, dev.shuterok.smartplayers.sim.NpcItemPickupPolicy.INVENTORY_CAPACITY);
        assertFalse(NpcMarketDemand.canStore(2_303, 2));
        assertFalse(NpcMarketDemand.canStore(2_304, 1));
        assertFalse(NpcMarketDemand.canStore(0, 0));
    }

    @Test
    void enchantingHallAndLapisDemandFollowTheNpcsActualProgression() {
        NpcProfile builder = new NpcProfile("hall-buyer", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.homeBuilt = true;
        builder.homeTier = 4;
        builder.structureSites.put("workshop", "built|10|64|10");
        builder.structureSites.put("warehouse", "built|20|64|20");
        builder.structureSites.put("smithy", "built|25|64|20");

        assertEquals(15, NpcMarketDemand.wantedQuantity(builder, "minecraft:bookshelf"));
        assertEquals(1, NpcMarketDemand.wantedQuantity(builder, "minecraft:enchanting_table"));
        assertEquals(4, NpcMarketDemand.wantedQuantity(builder, "minecraft:obsidian"));
        assertEquals(2, NpcMarketDemand.wantedQuantity(builder, "minecraft:diamond"));

        builder.addItem("minecraft:bookshelf", 15);
        builder.addItem("minecraft:enchanting_table", 1);
        builder.addItem("minecraft:obsidian", 4);
        builder.addItem("minecraft:diamond", 2);
        builder.structureSites.put("enchanting_hall", "built|30|64|30");
        builder.experiencePoints = NpcExperienceProgression.pointsForLevel(30);
        builder.equippedTool = "minecraft:diamond_pickaxe";

        assertEquals(3, NpcMarketDemand.wantedQuantity(builder, "minecraft:lapis_lazuli"));
        builder.addItem("minecraft:lapis_lazuli", 3);
        assertEquals(0, NpcMarketDemand.wantedQuantity(builder, "minecraft:lapis_lazuli"));
    }

    @Test
    void woolMarketDemandMatchesTheColorNeededForTheNpcsBed() {
        NpcProfile builder = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        builder.homeBuilt = true;
        builder.homeTier = 1;
        builder.addItem("minecraft:black_wool", 2);

        assertEquals(1, NpcMarketDemand.wantedQuantity(builder, "minecraft:black_wool"));
        assertEquals(0, NpcMarketDemand.wantedQuantity(builder, "minecraft:white_wool"));
        assertEquals(3, NpcMarketplace.minimumLotSize("minecraft:black_wool"));
    }

    @Test
    void onlyProfilesWithARealNeedRequestProfessionSpecificGoods() {
        NpcProfile miner = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        assertEquals(0, NpcMarketDemand.wantedQuantity(miner, "minecraft:emerald"));

        NpcProfile trader = new NpcProfile("trader", "Trader", -1, 0, 64, 0);
        trader.profession = "trader";
        assertEquals(4, NpcMarketDemand.wantedQuantity(trader, "minecraft:emerald"));
        trader.addItem("minecraft:emerald", 2);
        assertEquals(2, NpcMarketDemand.wantedQuantity(trader, "minecraft:emerald"));
    }
}
