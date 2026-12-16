package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcHouseBuilderTest {
    @Test
    void progressionStartsWithAHutAndThenRequiresRealUpgradeMaterials() {
        NpcProfile profile = new NpcProfile("npc-house", "Builder", -1, 0, 64, 0);
        profile.addItem("minecraft:oak_log", 14);

        assertEquals(1, NpcHouseBuilder.nextAffordableTier(profile));
        assertTrue(NpcHouseBuilder.planNextVirtual(profile));
        assertEquals(1, profile.homeTier);
        assertEquals("oak", profile.homeStyle);
        assertEquals("temperate_cottage", profile.homeArchitecture);
        assertTrue(profile.homeBuilt);
        assertTrue(profile.virtualHomePending);
        assertEquals(0, profile.totalLogs());
        profile.virtualHomePending = false; // The hut was materialized in a loaded chunk.
        profile.biomeId = "minecraft:desert"; // The saved home's design must not change with later movement.

        profile.addItem("minecraft:spruce_log", 32);
        assertEquals(0, NpcHouseBuilder.nextAffordableTier(profile));
        profile.addItem("minecraft:cobblestone", 24);
        assertEquals(2, NpcHouseBuilder.nextAffordableTier(profile));
        assertTrue(NpcHouseBuilder.planNextVirtual(profile));
        assertEquals(2, profile.homeTier);
        assertEquals("oak", profile.homeStyle, "upgrades should preserve the original wood palette");
        assertEquals("temperate_cottage", profile.homeArchitecture,
                "upgrades must preserve the initial architecture even after the NPC changes biome");
        assertTrue(profile.virtualHomePending);
        assertEquals(0, profile.totalLogs());
        assertEquals(0, profile.countItem("minecraft:cobblestone"));
    }

    @Test
    void stoneAndPremiumTiersHaveHigherResourceRequirements() {
        NpcProfile profile = new NpcProfile("npc-house", "Builder", -1, 0, 64, 0);
        profile.homeBuilt = true;
        profile.homeTier = 2;
        profile.homeStyle = "spruce";

        profile.addItem("minecraft:oak_log", 44);
        profile.addItem("minecraft:stone", 71);
        assertEquals(0, NpcHouseBuilder.nextAffordableTier(profile));
        profile.addItem("minecraft:stone", 1);
        assertEquals(3, NpcHouseBuilder.nextAffordableTier(profile));
        assertTrue(NpcHouseBuilder.planNextVirtual(profile));
        assertEquals(3, profile.homeTier);
        assertEquals("spruce", profile.homeStyle);
        profile.virtualHomePending = false;

        profile.addItem("minecraft:oak_log", 64);
        profile.addItem("minecraft:deepslate", 128);
        assertEquals(0, NpcHouseBuilder.nextAffordableTier(profile));
        profile.addItem("minecraft:iron_ingot", 8);
        assertEquals(4, NpcHouseBuilder.nextAffordableTier(profile));
        assertTrue(NpcHouseBuilder.planNextVirtual(profile));
        assertEquals(4, profile.homeTier);
        assertEquals(0, profile.countItem("minecraft:iron_ingot"));
    }

    @Test
    void legacyHomesAreTreatedAsStarterHutsRatherThanBuiltAgain() {
        NpcProfile profile = new NpcProfile("npc-house", "Builder", -1, 12, 64, 12);
        profile.homeBuilt = true; // Pre-tier save migration.
        profile.addItem("minecraft:oak_log", 32);
        profile.addItem("minecraft:cobblestone", 24);

        assertEquals(1, NpcHouseBuilder.effectiveTier(profile));
        assertEquals(2, NpcHouseBuilder.nextAffordableTier(profile),
                "legacy home data must be recognized as the starter-hut tier");
    }

    @Test
    void virtualHousePlanDoesNotConsumeMaterialsWhenTheTierIsUnaffordable() {
        NpcProfile profile = new NpcProfile("npc-house", "Builder", -1, 10, 64, -10);
        profile.addItem("minecraft:oak_log", 11);

        assertFalse(NpcHouseBuilder.planNextVirtual(profile));
        assertEquals(11, profile.totalLogs());
        assertFalse(profile.homeBuilt);
        assertFalse(profile.virtualHomePending);
    }
}
