package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcRespawnManagerTest {
    @Test
    void respawnDeadlineIsOneMinuteAndCannotOverflow() {
        assertEquals(1_200L, NpcRespawnManager.deadline(0L));
        assertEquals(5_200L, NpcRespawnManager.deadline(4_000L));
        assertEquals(Long.MAX_VALUE, NpcRespawnManager.deadline(Long.MAX_VALUE - 10L));
    }

    @Test
    void deadNpcDoesNotReturnBeforeItsDeadline() {
        NpcProfile profile = deadProfile();
        profile.respawnAtTick = 2_000L;

        assertFalse(NpcRespawnManager.respawnIfDue(profile, 1_999L));
        assertFalse(profile.alive);
        assertEquals(0, profile.respawnCount);
    }

    @Test
    void respawnRestoresSurvivalNeedsAndReturnsToTheSavedDeathLocation() {
        NpcProfile profile = deadProfile();
        profile.deathX = 120;
        profile.deathY = 65;
        profile.deathZ = -42;
        profile.respawnAtTick = 1_200L;
        profile.health = 0;
        profile.hunger = 0;
        profile.lastStarvationTick = 900L;
        profile.combatTargetId = "old-life-zombie";
        profile.combatTargetHealth = 3.0F;
        profile.combatLastProgressTick = 1_000L;

        assertTrue(NpcRespawnManager.respawnIfDue(profile, 1_200L));
        assertTrue(profile.alive);
        assertEquals(20, profile.health);
        assertEquals(100, profile.hunger);
        assertEquals(-1L, profile.lastStarvationTick);
        assertEquals("", profile.combatTargetId);
        assertEquals(-1.0F, profile.combatTargetHealth);
        assertEquals(0L, profile.combatLastProgressTick);
        assertEquals(1, profile.respawnCount);
        assertEquals(1_200L, profile.lastFoodTick);
        assertEquals(120, profile.x);
        assertEquals(65, profile.y);
        assertEquals(-42, profile.z);
        assertEquals(0L, profile.respawnAtTick);
    }

    @Test
    void respawnKeepsOldLifeDeathDropsSeparateFromTheNewInventory() {
        NpcProfile profile = deadProfile();
        profile.deaths = 2;
        profile.pendingDeathDrops = true;
        profile.pendingDeathInventory.put("minecraft:diamond", 3);
        profile.pendingDeathTool = "minecraft:iron_pickaxe";
        profile.pendingDeathToolDamage = 17;
        profile.inventory.clear();
        profile.respawnAtTick = 500L;

        assertTrue(NpcRespawnManager.respawnIfDue(profile, 500L));
        assertTrue(profile.alive);
        assertEquals(2, profile.deaths);
        assertEquals(1, profile.respawnCount);
        assertTrue(profile.inventory.isEmpty(),
                "old-life drops must not be copied into the new life inventory");
        assertTrue(profile.pendingDeathDrops);
        assertEquals(3, profile.pendingDeathInventory.get("minecraft:diamond"));
        assertEquals("minecraft:iron_pickaxe", profile.pendingDeathTool);
        assertEquals(17, profile.pendingDeathToolDamage);
    }

    @Test
    void establishedNpcReturnsOutsideItsHomeInsteadOfInsideTheRoof() {
        NpcProfile profile = deadProfile();
        profile.homeBuilt = true;
        profile.homeTier = 3;
        profile.homeX = 300;
        profile.homeY = 70;
        profile.homeZ = -100;
        profile.respawnAtTick = 100L;

        assertTrue(NpcRespawnManager.respawnIfDue(profile, 100L));
        assertEquals(300, profile.x);
        assertEquals(71, profile.y);
        assertEquals(-94, profile.z);
    }

    @Test
    void respawnKeepsTheDeathDimensionWhenTheHomeIsInAnotherDimension() {
        NpcProfile profile = deadProfile();
        profile.dimensionId = "minecraft:the_nether";
        profile.deathDimensionId = "minecraft:the_nether";
        profile.homeDimensionId = "minecraft:overworld";
        profile.homeBuilt = true;
        profile.homeTier = 4;
        profile.homeX = 100;
        profile.homeY = 70;
        profile.homeZ = 100;
        profile.deathX = -40;
        profile.deathY = 64;
        profile.deathZ = 25;
        profile.respawnAtTick = 300L;

        assertTrue(NpcRespawnManager.respawnIfDue(profile, 300L));
        assertEquals("minecraft:the_nether", profile.dimensionId);
        assertEquals(-40, profile.x);
        assertEquals(64, profile.y);
        assertEquals(25, profile.z);
    }

    @Test
    void virtualPendingHouseIsNotUsedAsARespawnPoint() {
        NpcProfile profile = deadProfile();
        profile.homeBuilt = true;
        profile.virtualHomePending = true;
        profile.homeX = 300;
        profile.homeY = 70;
        profile.homeZ = -100;
        profile.deathX = 5;
        profile.deathY = 66;
        profile.deathZ = 9;
        profile.respawnAtTick = 100L;

        assertTrue(NpcRespawnManager.respawnIfDue(profile, 100L));
        assertEquals(5, profile.x);
        assertEquals(66, profile.y);
        assertEquals(9, profile.z);
    }

    private static NpcProfile deadProfile() {
        NpcProfile profile = new NpcProfile("npc-test", "Test NPC", -1, 0, 64, 0);
        profile.alive = false;
        profile.health = 0;
        return profile;
    }
}
