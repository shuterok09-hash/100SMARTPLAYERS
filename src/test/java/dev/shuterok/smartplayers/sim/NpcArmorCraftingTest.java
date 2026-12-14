package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.util.RandomSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcArmorCraftingTest {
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
    void armorUpgradesUseRealNetheriteIngotsAndPreserveWear() {
        NpcProfile npc = new NpcProfile("npc-diamond", "Diamond", -1, 0, 64, 0);
        npc.helmet = "minecraft:diamond_helmet";
        npc.helmetDamage = 181;
        npc.addItem("minecraft:netherite_ingot", 1);

        assertTrue(NpcArmorCrafting.craftBestArmor(npc));
        assertEquals("minecraft:netherite_helmet", npc.helmet);
        assertTrue(npc.helmetDamage > 0);
        assertEquals(0, npc.countItem("minecraft:netherite_ingot"));
    }

    @Test
    void armorWearsAndBreaksDuringDamage() {
        NpcProfile npc = new NpcProfile("npc-leather", "Leather", -1, 0, 64, 0);
        npc.helmet = "minecraft:leather_helmet";

        for (int i = 0; i < 54; i++) {
            assertFalse(NpcArmorCrafting.damageRandomPiece(npc, RandomSource.create(i)));
        }
        assertTrue(NpcArmorCrafting.damageRandomPiece(npc, RandomSource.create(55)));
        assertEquals("", npc.helmet);
        assertEquals(0, npc.helmetDamage);
    }

    @Test
    void emptyArmorDoesNotReduceDamage() {
        NpcProfile npc = new NpcProfile("npc-unarmored", "Unarmored", -1, 0, 64, 0);
        assertEquals(0, NpcArmorCrafting.armorPoints(npc));
        assertFalse(NpcArmorCrafting.damageRandomPiece(npc, RandomSource.create(1L)));
    }
}
