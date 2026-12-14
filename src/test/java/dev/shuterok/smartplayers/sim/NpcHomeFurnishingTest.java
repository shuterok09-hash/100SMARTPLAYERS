package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcHomeFurnishingTest {
    @Test
    void bedConsumesThreeMatchingWoolAndRealWoodForThreePlanks() {
        NpcProfile npc = builtHome();
        npc.addItem("minecraft:white_wool", 3);
        npc.addItem("minecraft:oak_log", 1);

        assertFalse(NpcHomeFurnishing.needsWool(npc));
        assertTrue(NpcHomeFurnishing.prepareNextItem(npc));

        assertEquals(1, npc.countItem("minecraft:white_bed"));
        assertEquals(0, npc.countItem("minecraft:white_wool"));
        assertEquals(0, npc.countItem("minecraft:oak_log"));
        assertEquals(1, npc.countItem("minecraft:oak_planks"));
        assertFalse(npc.homeFurnished, "crafting furniture is not the same as placing it in the world");
    }

    @Test
    void homeKeepsAConsistentWoolColorUntilItsBedRecipeIsComplete() {
        NpcProfile npc = builtHome();
        npc.addItem("minecraft:black_wool", 2);
        npc.addItem("minecraft:white_wool", 1);

        assertEquals("minecraft:black_wool", NpcHomeFurnishing.neededWoolItemId(npc));
        assertTrue(NpcHomeFurnishing.needsWool(npc));
    }

    @Test
    void woolOfDifferentColorsCannotBeCombinedIntoOneBed() {
        NpcProfile npc = builtHome();
        npc.addItem("minecraft:white_wool", 2);
        npc.addItem("minecraft:black_wool", 2);

        assertTrue(NpcHomeFurnishing.needsWool(npc));
        assertFalse(NpcHomeFurnishing.prepareNextItem(npc));
        assertEquals(2, npc.countItem("minecraft:white_wool"));
        assertEquals(2, npc.countItem("minecraft:black_wool"));
    }

    @Test
    void chestAndCraftingTableUsePlanksFromStoredLogs() {
        NpcProfile npc = builtHome();
        npc.addItem("minecraft:oak_log", 3);

        assertTrue(NpcHomeFurnishing.prepareNextItem(npc));
        assertEquals(1, npc.countItem("minecraft:chest"));
        assertEquals(1, npc.countItem("minecraft:oak_log"),
                "the recipe must not convert or consume a third log unnecessarily");
        assertEquals(0, npc.countItem("minecraft:oak_planks"));

        assertTrue(NpcHomeFurnishing.prepareNextItem(npc));
        assertEquals(1, npc.countItem("minecraft:crafting_table"));
        assertEquals(0, npc.countItem("minecraft:oak_planks"));
        assertEquals(0, npc.countItem("minecraft:oak_log"));
    }

    @Test
    void furnaceRequiresEightRealCobblestone() {
        NpcProfile npc = builtHome();
        npc.addItem("minecraft:cobblestone", 7);
        assertFalse(NpcHomeFurnishing.prepareNextItem(npc));
        assertEquals(7, npc.countItem("minecraft:cobblestone"));

        npc.addItem("minecraft:cobblestone", 1);
        assertTrue(NpcHomeFurnishing.prepareNextItem(npc));
        assertEquals(1, npc.countItem("minecraft:furnace"));
        assertEquals(0, npc.countItem("minecraft:cobblestone"));
    }

    @Test
    void torchesRequireCoalAndSticksAndProduceFourLights() {
        NpcProfile npc = builtHome();
        npc.addItem("minecraft:coal", 1);
        assertFalse(NpcHomeFurnishing.prepareNextItem(npc));
        npc.addItem("minecraft:stick", 1);

        assertTrue(NpcHomeFurnishing.prepareNextItem(npc));
        assertEquals(4, npc.countItem("minecraft:torch"));
        assertEquals(0, npc.countItem("minecraft:coal"));
        assertEquals(0, npc.countItem("minecraft:stick"));
    }

    @Test
    void furnishingTaskIsNotSelectedWithoutMaterialsOrMeansToAcquireWool() {
        NpcProfile profile = builtHome();
        assertFalse(NpcHomeFurnishing.canProgress(profile));

        profile.addItem("minecraft:iron_ingot", 2);
        assertTrue(NpcHomeFurnishing.canProgress(profile));
    }

    @Test
    void furnishingCanProgressFromExistingPlanksOrPreparedBedMaterials() {
        NpcProfile fromPlanks = builtHome();
        fromPlanks.addItem("minecraft:oak_planks", 8);
        assertTrue(NpcHomeFurnishing.canProgress(fromPlanks));

        NpcProfile fromBed = builtHome();
        fromBed.addItem("minecraft:white_wool", 3);
        fromBed.addItem("minecraft:oak_planks", 3);
        assertTrue(NpcHomeFurnishing.canProgress(fromBed));
    }

    @Test
    void furnishingDoesNotStayActiveAfterEveryFurnishingPieceIsInstalled() {
        NpcProfile profile = builtHome();
        profile.homeFurnished = true;
        assertFalse(NpcHomeFurnishing.canProgress(profile));
    }

    private static NpcProfile builtHome() {
        NpcProfile npc = new NpcProfile("npc-home", "Home Builder", -1, 0, 64, 0);
        npc.homeBuilt = true;
        npc.homeTier = 1;
        npc.homeX = 0;
        npc.homeY = 64;
        npc.homeZ = 0;
        return npc;
    }
}
