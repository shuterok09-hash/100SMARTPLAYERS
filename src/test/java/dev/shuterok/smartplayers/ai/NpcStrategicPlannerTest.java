package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcStrategicPlannerTest {
    private static NpcProfile furnishedMiner() {
        NpcProfile profile = new NpcProfile("strategic-npc", "Miner", 1, 0, 64, 0);
        profile.profession = "miner";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = "minecraft:overworld";
        profile.dimensionId = "minecraft:overworld";
        return profile;
    }

    @Test
    void longTermArmorGoalStartsOnlyForAnNpcWithAUsableHome() {
        NpcProfile homeless = furnishedMiner();
        homeless.homeFurnished = false;
        assertFalse(NpcStrategicPlanner.refresh(homeless, 100));
        assertFalse(NpcStrategicPlanner.hasIronArmorGoal(homeless));

        NpcProfile ready = furnishedMiner();
        assertTrue(NpcStrategicPlanner.refresh(ready, 100));
        assertTrue(NpcStrategicPlanner.hasIronArmorGoal(ready));
        assertEquals(100L, ready.strategicGoalSinceTick);
        assertEquals(24, NpcArmorCrafting.missingIronIngots(ready));
    }

    @Test
    void armorBudgetCountsOnlySlotsBelowIronAndDoesNotDuplicateStoredBetterArmor() {
        NpcProfile profile = furnishedMiner();
        profile.helmet = "minecraft:iron_helmet";
        profile.chestplate = "minecraft:diamond_chestplate";
        profile.richInventory.add(new dev.shuterok.smartplayers.data.NpcStoredStack(
                "minecraft:iron_leggings", 1, "", 0));
        profile.richInventory.add(new dev.shuterok.smartplayers.data.NpcStoredStack(
                "minecraft:iron_boots", 1, "", 0));

        assertEquals(0, NpcArmorCrafting.missingIronIngots(profile));
    }

    @Test
    void dependencyChainMovesFromWoodToCobblestoneToIronOre() {
        NpcProfile profile = furnishedMiner();
        NpcStrategicPlanner.refresh(profile, 1);

        assertEquals(1, NpcStrategicPlanner.requiredPickaxeTier(profile));
        assertTrue(NpcStrategicPlanner.needsWoodForPickaxe(profile));

        profile.addItem("minecraft:oak_log", 2);
        profile.equippedTool = "minecraft:wooden_pickaxe";
        assertFalse(NpcStrategicPlanner.needsWoodForPickaxe(profile));
        assertTrue(NpcStrategicPlanner.needsCobblestone(profile));

        profile.addItem("minecraft:cobblestone", 3);
        assertFalse(NpcStrategicPlanner.needsCobblestone(profile));
        assertEquals(2, NpcStrategicPlanner.requiredPickaxeTier(profile));

        profile.equippedTool = "minecraft:stone_pickaxe";
        assertTrue(NpcToolCrafting.hasPickaxeAtTier(profile, 2));
        assertTrue(NpcStrategicPlanner.needsIronOre(null, profile));

        profile.addItem("minecraft:raw_iron", 24);
        assertFalse(NpcStrategicPlanner.needsIronOre(null, profile));
        assertEquals(78, NpcStrategicPlanner.virtualTaskPriority(profile));
    }

    @Test
    void collectedIronIsActuallyCraftedIntoTheCompleteArmorSet() {
        NpcProfile profile = furnishedMiner();
        NpcStrategicPlanner.refresh(profile, 10);
        profile.addItem("minecraft:iron_ingot", 24);

        assertTrue(NpcArmorCrafting.craftBestArmor(profile));
        assertEquals("minecraft:iron_helmet", profile.helmet);
        assertEquals("minecraft:iron_chestplate", profile.chestplate);
        assertEquals("minecraft:iron_leggings", profile.leggings);
        assertEquals("minecraft:iron_boots", profile.boots);
        assertEquals(0, profile.countItem("minecraft:iron_ingot"));
        assertEquals(0, NpcArmorCrafting.missingIronIngots(profile));

        NpcStrategicPlanner.refresh(profile, 20);
        assertFalse(NpcStrategicPlanner.hasIronArmorGoal(profile));
    }

    @Test
    void longTermGoalSurvivesCompletionOfIndividualShortTasks() {
        NpcProfile profile = furnishedMiner();
        NpcStrategicPlanner.refresh(profile, 10);
        assertEquals("strategic_progression", NpcTaskPlanner.select(profile, 11,
                new NpcTaskPlanner.Candidate("strategic_progression", 78),
                new NpcTaskPlanner.Candidate("resource_gather", 34)));

        NpcTaskPlanner.complete(profile);
        assertEquals("idle", profile.activeTask);
        assertTrue(NpcStrategicPlanner.hasIronArmorGoal(profile));
        assertEquals(78, NpcStrategicPlanner.virtualTaskPriority(profile));
    }

    @Test
    void completedIronArmorClearsThePersistentGoal() {
        NpcProfile profile = furnishedMiner();
        profile.helmet = "minecraft:iron_helmet";
        profile.chestplate = "minecraft:iron_chestplate";
        profile.leggings = "minecraft:iron_leggings";
        profile.boots = "minecraft:iron_boots";

        assertFalse(NpcStrategicPlanner.refresh(profile, 500));
        assertFalse(NpcStrategicPlanner.hasIronArmorGoal(profile));
        assertEquals(-1, NpcStrategicPlanner.virtualTaskPriority(profile));
    }
}
