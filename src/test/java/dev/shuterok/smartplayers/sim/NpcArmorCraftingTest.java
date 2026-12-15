package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcArmorCraftingTest {
    @Test
    void armorUpgradeAtCapacityConsumesIngredientsBeforeReturningTheOldPiece() {
        NpcProfile profile = new NpcProfile("armor-full", "Armor", -1, 0, 64, 0);
        profile.helmet = "minecraft:leather_helmet";
        profile.chestplate = "minecraft:diamond_chestplate";
        profile.leggings = "minecraft:diamond_leggings";
        profile.boots = "minecraft:diamond_boots";
        profile.addItem("minecraft:iron_ingot", 5);
        profile.addItem("minecraft:oak_log", 35 * 64);

        assertEquals(NpcProfile.INVENTORY_SLOTS, profile.usedInventorySlots());
        assertFalse(NpcArmorCrafting.craftBestArmor(profile));
        assertEquals("minecraft:leather_helmet", profile.helmet);
        assertEquals(5, profile.countItem("minecraft:iron_ingot"));
        assertEquals(0, profile.countItem("minecraft:leather_helmet"));
        assertEquals(NpcProfile.INVENTORY_SLOTS, profile.usedInventorySlots());
    }

    @Test
    void armorRecipesConsumeTheRequiredMaterialAndImproveProtection() {
        NpcProfile npc = new NpcProfile("npc-armored", "Armored", -1, 0, 64, 0);
        npc.addItem("minecraft:iron_ingot", 24);

        assertTrue(NpcArmorCrafting.craftBestArmor(npc));
        assertEquals("minecraft:iron_helmet", npc.helmet);
        assertEquals("minecraft:iron_chestplate", npc.chestplate);
        assertEquals("minecraft:iron_leggings", npc.leggings);
        assertEquals("minecraft:iron_boots", npc.boots);
        assertEquals(0, npc.countItem("minecraft:iron_ingot"));
        assertEquals(15, NpcArmorCrafting.armorPoints(npc));
    }

    @Test
    void diamondArmorOnlyUpgradesAtARealSmithingTable() {
        NpcProfile npc = new NpcProfile("npc-diamond", "Diamond", -1, 0, 64, 0);
        npc.helmet = "minecraft:diamond_helmet";
        npc.helmetDamage = 181;
        npc.addItem("minecraft:netherite_ingot", 1);

        assertFalse(NpcArmorCrafting.craftBestArmor(npc),
                "inventory materials alone must not bypass the real smithing-table task");
        assertEquals("minecraft:diamond_helmet", npc.helmet);
        assertEquals(181, npc.helmetDamage);
        assertEquals(1, npc.countItem("minecraft:netherite_ingot"));
    }

    @Test
    void allWornPiecesLoseDurabilityAndBreakIndependently() {
        NpcProfile npc = new NpcProfile("npc-leather", "Leather", -1, 0, 64, 0);
        npc.helmet = "minecraft:leather_helmet";
        npc.boots = "minecraft:leather_boots";

        assertFalse(NpcArmorCrafting.damageAllPieces(npc));
        assertEquals(1, npc.helmetDamage);
        assertEquals(1, npc.bootsDamage);

        for (int i = 0; i < 53; i++) assertFalse(NpcArmorCrafting.damageAllPieces(npc));
        assertTrue(NpcArmorCrafting.damageAllPieces(npc));
        assertEquals("", npc.helmet);
        assertEquals(0, npc.helmetDamage);
        assertEquals(55, npc.bootsDamage);

        for (int i = 0; i < 9; i++) assertFalse(NpcArmorCrafting.damageAllPieces(npc));
        assertTrue(NpcArmorCrafting.damageAllPieces(npc));
        assertEquals("", npc.boots);
        assertEquals(0, npc.bootsDamage);
    }

    @Test
    void effectiveArmorUsesTheVanillaToughnessFormula() {
        NpcProfile npc = new NpcProfile("npc-iron", "Iron", -1, 0, 64, 0);
        npc.helmet = "minecraft:iron_helmet";
        npc.chestplate = "minecraft:iron_chestplate";
        npc.leggings = "minecraft:iron_leggings";
        npc.boots = "minecraft:iron_boots";

        assertEquals(15.0D, NpcArmorCrafting.armorPoints(npc));
        assertTrue(NpcArmorCrafting.effectiveArmorPoints(npc, 5.0D) < 15.0D);
    }

    @Test
    void emptyArmorDoesNotReduceDamage() {
        NpcProfile npc = new NpcProfile("npc-unarmored", "Unarmored", -1, 0, 64, 0);
        assertEquals(0, NpcArmorCrafting.armorPoints(npc));
        assertFalse(NpcArmorCrafting.damageRandomPiece(npc, RandomSource.create(1L)));
    }
}
