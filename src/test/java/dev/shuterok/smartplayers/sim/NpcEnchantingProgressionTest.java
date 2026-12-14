package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcEnchantingProgressionTest {
    @Test
    void marketEligibilityChecksEquipmentWithoutBootstrappingItemRegistries() {
        NpcProfile profile = new NpcProfile("enchanter", "Enchanter", -1, 0, 64, 0);
        assertFalse(NpcEnchantingProgression.hasEnchantableEquipment(profile));

        profile.equippedTool = "minecraft:diamond_pickaxe";
        assertTrue(NpcEnchantingProgression.hasEnchantableEquipment(profile));

        profile.equippedToolData = "{\\"components\\":{\\"minecraft:enchantments\\":{}}}";
        assertFalse(NpcEnchantingProgression.hasEnchantableEquipment(profile));

        profile.equippedTool = "";
        profile.equippedToolData = "";
        profile.helmet = "minecraft:diamond_helmet";
        assertTrue(NpcEnchantingProgression.hasEnchantableEquipment(profile));
    }
}
