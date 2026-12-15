package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcMobCombatSimulatorTest {
    @Test
    void darknessAndExposedBiomeIncreaseThreatWhileHomeAndWatchtowerReduceIt() {
        NpcProfile profile = new NpcProfile("exposed", "Exposed", -1, 0, 64, 0);
        profile.biomeId = "minecraft:dark_forest";
        int day = NpcMobCombatSimulator.encounterChancePerThousand(profile, 6_000L);
        int night = NpcMobCombatSimulator.encounterChancePerThousand(profile, 18_000L);
        assertTrue(night > day);

        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeX = profile.x;
        profile.homeY = profile.y;
        profile.homeZ = profile.z;
        int atHome = NpcMobCombatSimulator.encounterChancePerThousand(profile, 18_000L);
        assertTrue(atHome < night);

        profile.structureSites.put("watchtower", "built|10|64|10");
        assertTrue(NpcMobCombatSimulator.encounterChancePerThousand(profile, 18_000L) < atHome);
    }

    @Test
    void betterEquipmentImprovesTheChanceOfWinningAnOffscreenEncounter() {
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        int unarmedChance = NpcMobCombatSimulator.victoryChance(profile);
        profile.equippedTool = "minecraft:iron_sword";
        profile.helmet = "minecraft:iron_helmet";
        profile.chestplate = "minecraft:iron_chestplate";
        profile.leggings = "minecraft:iron_leggings";
        profile.boots = "minecraft:iron_boots";
        int equippedChance = NpcMobCombatSimulator.victoryChance(profile);
        assertTrue(equippedChance > unarmedChance);
        assertTrue(equippedChance <= 85);
    }

    @Test
    void victoryRewardsSurvivalLootAndWearsTheWeapon() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        profile.equippedTool = "minecraft:wooden_sword";
        data.profiles.put(profile.uuid, profile);

        assertTrue(NpcMobCombatSimulator.resolveEncounter(data, profile, 200,
                "zombie", 4, true));
        assertEquals(1, profile.kills);
        assertEquals(1, profile.countItem("minecraft:rotten_flesh"));
        assertEquals(1, profile.equippedToolDamage);
    }

    @Test
    void offscreenNetherCombatRewardsHoglinLootAndExperience() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("nether-fighter", "Nether Fighter", -1, 0, 64, 0);
        profile.dimensionId = NpcDimensionPolicy.NETHER;
        data.profiles.put(profile.uuid, profile);

        long beforeXp = profile.experiencePoints;
        assertTrue(NpcMobCombatSimulator.resolveEncounter(data, profile, 2_000,
                "hoglin", 5, true));
        assertEquals(1, profile.kills);
        assertTrue(profile.experiencePoints > beforeXp);
        assertTrue(profile.countItem("minecraft:raw_porkchop") >= 2);
        assertTrue(profile.countItem("minecraft:raw_porkchop") <= 4);
    }

    @Test
    void netherBiomeRaisesOffscreenThreatRate() {
        NpcProfile overworld = new NpcProfile("overworld", "Overworld", -1, 0, 64, 0);
        NpcProfile nether = new NpcProfile("nether", "Nether", -1, 0, 64, 0);
        nether.dimensionId = NpcDimensionPolicy.NETHER;
        nether.biomeId = "minecraft:basalt_deltas";
        assertTrue(NpcMobCombatSimulator.encounterChancePerThousand(nether, 6_000L)
                > NpcMobCombatSimulator.encounterChancePerThousand(overworld, 6_000L));
    }

    @Test
    void lostEncounterDamagesHealthArmorAndCanTriggerNormalDeathAndRespawn() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        profile.health = 2;
        profile.addItem("minecraft:diamond", 1);
        data.profiles.put(profile.uuid, profile);

        assertFalse(NpcMobCombatSimulator.resolveEncounter(data, profile, 500,
                "skeleton", 5, false));
        assertFalse(profile.alive);
        assertEquals(1, profile.deaths);
        assertTrue(profile.deathCause.contains("skeleton"));
        assertTrue(profile.respawnAtTick > 500);
        assertTrue(profile.pendingDeathDrops);
        assertEquals(1, profile.pendingDeathInventory.get("minecraft:diamond"));
    }
}
