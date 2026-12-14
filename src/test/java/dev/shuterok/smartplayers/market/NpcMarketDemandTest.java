package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcProfile;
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
