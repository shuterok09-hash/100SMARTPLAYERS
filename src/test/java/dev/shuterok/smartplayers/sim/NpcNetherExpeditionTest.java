package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcNetherExpeditionTest {
    @Test
    void portalAndNetherStructurePhasesRequireTheRealEntity() {
        NpcProfile profile = new NpcProfile("journey", "Journey", -1, 0, 64, 0);

        for (String phase : new String[]{"site_search", "building", "entering",
                "returning", "exploring"}) {
            profile.structureSites.put("nether_expedition_state", phase);
            assertTrue(NpcNetherExpedition.requiresPhysicalPresence(profile), phase);
        }

        profile.structureSites.put("nether_expedition_state", "building");
        assertTrue(NpcNetherExpedition.requiresLoadedWorld(profile));
        profile.structureSites.put("nether_expedition_state", "entering");
        assertTrue(NpcNetherExpedition.requiresLoadedWorld(profile));
        profile.structureSites.put("nether_expedition_state", "returning");
        assertTrue(NpcNetherExpedition.requiresLoadedWorld(profile));

        profile.structureSites.put("nether_expedition_state", "exploring");
        assertFalse(NpcNetherExpedition.requiresLoadedWorld(profile));

        profile.structureSites.put("nether_expedition_state", "idle");
        assertFalse(NpcNetherExpedition.requiresPhysicalPresence(profile));
        assertFalse(NpcNetherExpedition.requiresLoadedWorld(profile));
    }

    @Test
    void structureSearchChunkWindowCannotCrossTheNetherTravelEnvelope() {
        assertEquals(6, NpcNetherExpedition.structureSearchRadiusWithinBounds(
                new net.minecraft.core.BlockPos(0, 64, 0)));
        assertEquals(-1, NpcNetherExpedition.structureSearchRadiusWithinBounds(
                new net.minecraft.core.BlockPos(120, 64, 0)));
        assertEquals(-1, NpcNetherExpedition.structureSearchRadiusWithinBounds(
                new net.minecraft.core.BlockPos(-120, 64, 0)));
        assertEquals(-1, NpcNetherExpedition.structureSearchRadiusWithinBounds(
                new net.minecraft.core.BlockPos(121, 64, 0)));
    }

    @Test
    void NetherRouteRiskRanksDangerousBiomesAndRewardsSaferBiomes() {
        assertTrue(NpcNetherExpedition.netherBiomeRisk("minecraft:basalt_deltas")
                > NpcNetherExpedition.netherBiomeRisk("minecraft:nether_wastes"));
        assertTrue(NpcNetherExpedition.netherBiomeRisk("minecraft:soul_sand_valley")
                > NpcNetherExpedition.netherBiomeRisk("minecraft:warped_forest"));
        assertEquals(0, NpcNetherExpedition.netherBiomeRisk("minecraft:unknown"));
    }

    @Test
    void anyPreparedProfessionCanStartWithDiamondMiningEquipment() {
        NpcProfile profile = new NpcProfile("prepared-builder", "Prepared Builder", -1, 0, 64, 0);
        profile.profession = "builder";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = NpcDimensionPolicy.OVERWORLD;
        profile.equippedTool = "minecraft:diamond_pickaxe";
        profile.addItem("minecraft:obsidian", 10);
        profile.addItem("minecraft:flint_and_steel", 1);
        profile.addItem("minecraft:bread", 6);
        profile.hunger = 80;
        profile.health = 20;

        assertTrue(NpcNetherExpedition.shouldStart(profile));
        assertTrue(NpcNetherExpedition.requiresPhysicalPresence(profile));
        assertTrue(NpcNetherExpedition.requiresLoadedWorld(profile));
    }

    @Test
    void readyMinerMustRemainPhysicalWhenAnExpeditionIsReadyToStart() {
        NpcProfile profile = new NpcProfile("ready", "Ready", -1, 0, 64, 0);
        profile.profession = "miner";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = NpcDimensionPolicy.OVERWORLD;
        profile.equippedTool = "minecraft:diamond_pickaxe";
        profile.addItem("minecraft:obsidian", 10);
        profile.addItem("minecraft:flint_and_steel", 1);
        profile.addItem("minecraft:bread", 6);
        profile.hunger = 80;
        profile.health = 20;

        assertTrue(NpcNetherExpedition.shouldStart(profile));
        assertTrue(NpcNetherExpedition.requiresPhysicalPresence(profile));
        assertTrue(NpcNetherExpedition.requiresLoadedWorld(profile));
    }
    @Test
    void diamondAxeCannotQualifyForAnObsidianMiningNetherExpedition() {
        NpcProfile profile = new NpcProfile("diamond-axe", "Diamond Axe", -1, 0, 64, 0);
        profile.profession = "builder";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = NpcDimensionPolicy.OVERWORLD;
        profile.equippedTool = "minecraft:diamond_axe";
        profile.addItem("minecraft:obsidian", 10);
        profile.addItem("minecraft:flint_and_steel", 1);
        profile.addItem("minecraft:bread", 6);
        profile.hunger = 80;
        profile.health = 20;

        assertFalse(NpcNetherExpedition.shouldStart(profile));
        assertFalse(NpcNetherExpedition.requiresPhysicalPresence(profile));
    }

}
