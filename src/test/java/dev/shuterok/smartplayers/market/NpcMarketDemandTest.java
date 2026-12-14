package dev.shuterok.smartplayers.market;

import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcMarketDemandTest {
    @Test
    void diamondIsUsefulBeforeItBecomesTheImmediateNextRecipe() {
        NpcProfile miner = new NpcProfile("buyer", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.equippedTool = "minecraft:wooden_pickaxe";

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
    void npcBuysAnUnderpricedDiamondEvenWhenItsImmediateToolRecipeNeedsCobblestone() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile buyer = new NpcProfile("buyer", "Miner", -1, 0, 64, 0);
        buyer.profession = "miner";
        buyer.equippedTool = "minecraft:wooden_pickaxe";
        buyer.coins = 30L;
        data.profiles.put(buyer.uuid, buyer);

        String encoded = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE,
                new ItemStack(Items.DIAMOND)).getOrThrow().toString();
        data.createListing("player-seller", "Seller", encoded, 1L);

        assertEquals("minecraft:cobblestone", NpcMarketplace.nextToolIngredient(buyer));
        NpcMarketplace.buyUnderpricedUsefulGoods(buyer, data);

        assertEquals(1, buyer.countItem("minecraft:diamond"));
        assertEquals(29L, buyer.coins);
        assertTrue(data.auction.isEmpty());
        assertTrue(buyer.lastAction.contains("discounted"));
        assertEquals(1, NpcToolCrafting.tierOf(buyer.equippedTool));
    }

    @Test
    void buyerKeepsItsMinimumCashReserveForSurvivalAndOtherNeeds() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile buyer = new NpcProfile("buyer", "Miner", -1, 0, 64, 0);
        buyer.profession = "miner";
        buyer.equippedTool = "minecraft:wooden_pickaxe";
        buyer.coins = 5L;
        data.profiles.put(buyer.uuid, buyer);

        String encoded = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE,
                new ItemStack(Items.DIAMOND)).getOrThrow().toString();
        data.createListing("player-seller", "Seller", encoded, 1L);

        NpcMarketplace.buyUnderpricedUsefulGoods(buyer, data);

        assertEquals(0, buyer.countItem("minecraft:diamond"));
        assertEquals(5L, buyer.coins);
        assertEquals(1, data.auction.size());
    }
}
