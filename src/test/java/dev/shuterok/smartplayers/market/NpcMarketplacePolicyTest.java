package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcMarketplacePolicyTest {
    @Test
    void unbuiltNpcKeepsTheNineLogsNeededForItsShelter() {
        NpcProfile npc = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        npc.homeBuilt = false;

        assertEquals(9, NpcMarketplace.reserveFor(npc, "minecraft:oak_log", 12));
    }

    @Test
    void builtNpcKeepsWoodForItsFirstToolAndLaterStickCrafting() {
        NpcProfile npc = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        npc.homeBuilt = true;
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
    void surplusBeyondReserveCanStillBeListed() {
        NpcProfile npc = new NpcProfile("miner", "Miner", -1, 0, 64, 0);
        assertEquals(8, NpcMarketplace.reserveFor(npc, "minecraft:iron_ingot", 20));
        assertEquals(12, 20 - NpcMarketplace.reserveFor(npc, "minecraft:iron_ingot", 20));
    }
}
