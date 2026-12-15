package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcAchievementsTest {
    @Test
    void achievementsFollowActualItemsEquipmentAndNpcMilestones() {
        NpcProfile npc = new NpcProfile("npc-achievement", "Oak", -1, 0, 64, 0);
        npc.addItem("minecraft:oak_log", 1);
        npc.addItem("minecraft:cobblestone", 3);
        npc.addItem("minecraft:stone_pickaxe", 1);
        npc.homeTier = 1;
        npc.homeBuilt = true;
        npc.kills = 1;
        npc.hasPlantedCrop = true;
        npc.structureSites.put("farmstead", "built|10|64|10");

        Map<String, String> earned = NpcAchievements.eligible(npc);

        assertEquals("Getting Wood", earned.get("getting_wood"));
        assertEquals("Stone Age", earned.get("stone_age"));
        assertEquals("Getting an Upgrade", earned.get("getting_an_upgrade"));
        assertEquals("A Place to Call Home", earned.get("home"));
        assertEquals("A Seedy Place", earned.get("a_seedy_place"));
        assertEquals("A Settlement Takes Shape", earned.get("settlement"));
        assertEquals("First Hunt", earned.get("first_hunt"));
    }

    @Test
    void higherTierMilestonesRecognizeIronDiamondsAndIronArmor() {
        NpcProfile npc = new NpcProfile("npc-gear", "Miner", -1, 0, 64, 0);
        npc.equippedTool = "minecraft:diamond_pickaxe";
        npc.helmet = "minecraft:iron_helmet";
        npc.addItem("minecraft:iron_ingot", 2);

        Map<String, String> earned = NpcAchievements.eligible(npc);

        assertEquals("Acquire Hardware", earned.get("acquire_hardware"));
        assertEquals("Diamonds!", earned.get("diamonds"));
        assertEquals("Suit Up", earned.get("suit_up"));
    }

    @Test
    void houseOrBetterGearDoesNotFakeEarlyAdvancements() {
        NpcProfile npc = new NpcProfile("npc-false-positive", "Builder", -1, 0, 64, 0);
        npc.homeTier = 3;
        npc.equippedTool = "minecraft:diamond_pickaxe";
        npc.helmet = "minecraft:leather_helmet";
        npc.structureSites.put("farmstead", "built|10|64|10");

        Map<String, String> earned = NpcAchievements.eligible(npc);

        assertFalse(earned.containsKey("getting_wood"));
        assertFalse(earned.containsKey("stone_age"));
        assertFalse(earned.containsKey("getting_an_upgrade"));
        assertFalse(earned.containsKey("suit_up"));
        assertFalse(earned.containsKey("a_seedy_place"));
        assertTrue(earned.containsKey("home"));
        assertTrue(earned.containsKey("settlement"));
    }

    @Test
    void emptyNpcHasNoAdvancements() {
        NpcProfile npc = new NpcProfile("npc-new", "New", -1, 0, 64, 0);
        assertTrue(NpcAchievements.eligible(npc).isEmpty());
    }
}
