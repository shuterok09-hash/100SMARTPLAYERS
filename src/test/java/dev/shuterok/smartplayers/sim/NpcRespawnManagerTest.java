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

        assertTrue(NpcRespawnManager.respawnIfDue(profile, 1_200L));
        assertTrue(profile.alive);
        assertEquals(20, profile.health);
        assertEquals(100, profile.hunger);
        assertEquals(-1L, profile.lastStarvationTick);
        assertEquals(1, profile.respawnCount);
        assertEquals(1_200L, profile.lastFoodTick);
        assertEquals(120, profile.x);
        assertEquals(65, profile.y);
        assertEquals(-42, profile.z);
        assertEquals(0L, profile.respawnAtTick);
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
