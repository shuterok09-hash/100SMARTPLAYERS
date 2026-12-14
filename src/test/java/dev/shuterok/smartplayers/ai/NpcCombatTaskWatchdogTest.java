package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcCombatTaskWatchdogTest {
    @Test
    void damageRenewsProgressButIdleTargetTimesOut() {
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);

        assertTrue(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 20.0F, 100));
        assertFalse(NpcCombatTaskWatchdog.timedOut(profile, 1_299, 1_200));
        assertTrue(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 16.0F, 1_000));
        assertFalse(NpcCombatTaskWatchdog.timedOut(profile, 2_199, 1_200));
        assertTrue(NpcCombatTaskWatchdog.timedOut(profile, 2_200, 1_200));
    }

    @Test
    void changingTargetsResetsWatchdogAndRejectedTargetGetsCooldown() {
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        assertTrue(NpcCombatTaskWatchdog.observe(profile, "skeleton-a", 20.0F, 10));
        assertTrue(NpcCombatTaskWatchdog.observe(profile, "skeleton-b", 20.0F, 20));
        assertFalse(NpcCombatTaskWatchdog.timedOut(profile, 1_219, 1_200));

        NpcCombatTaskWatchdog.reject(profile, "skeleton-b", 1_500);
        assertTrue(NpcCombatTaskWatchdog.isRejected(profile, "skeleton-b", 1_499));
        assertFalse(NpcCombatTaskWatchdog.isRejected(profile, "skeleton-b", 1_500));
        assertEquals("", profile.combatTargetId);
    }

    @Test
    void closingDistanceCountsAsProgressBeforeTheFirstHit() {
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        assertTrue(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 20.0F, 100.0D, 100));
        assertFalse(NpcCombatTaskWatchdog.timedOut(profile, 1_299, 1_200));

        assertTrue(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 20.0F, 64.0D, 1_000));
        assertFalse(NpcCombatTaskWatchdog.timedOut(profile, 2_199, 1_200));
        assertTrue(NpcCombatTaskWatchdog.timedOut(profile, 2_200, 1_200));
    }

    @Test
    void aTargetThatKeepsMovingAwayDoesNotFakeProgress() {
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        assertTrue(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 20.0F, 25.0D, 100));
        assertFalse(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 20.0F, 40.0D, 200));
        assertTrue(NpcCombatTaskWatchdog.timedOut(profile, 1_300, 1_200));
    }

    @Test
    void targetHealingDoesNotCountAsCombatProgress() {
        NpcProfile profile = new NpcProfile("fighter", "Fighter", -1, 0, 64, 0);
        assertTrue(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 15.0F, 100));
        assertFalse(NpcCombatTaskWatchdog.observe(profile, "zombie-a", 18.0F, 200));
        assertTrue(NpcCombatTaskWatchdog.timedOut(profile, 1_300, 1_200));
    }
}
