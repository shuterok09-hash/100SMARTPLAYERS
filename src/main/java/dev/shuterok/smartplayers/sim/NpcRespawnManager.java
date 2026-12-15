package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;

/** Restores the same persistent NPC identity after a survival death. */
public final class NpcRespawnManager {
    public static final long RESPAWN_DELAY_TICKS = 1_200L;

    private NpcRespawnManager() {
    }

    public static long deadline(long deathTick) {
        long safeTick = Math.max(0L, deathTick);
        return safeTick > Long.MAX_VALUE - RESPAWN_DELAY_TICKS
                ? Long.MAX_VALUE : safeTick + RESPAWN_DELAY_TICKS;
    }

    public static void tick(SmartPlayersSavedData data, long now) {
        if (data == null) return;
        boolean changed = false;
        for (NpcProfile profile : data.profiles.values()) {
            if (!respawnIfDue(profile, now)) continue;
            changed = true;
            if (profile.deathClanId != null && !profile.deathClanId.isBlank()
                    && data.clans.containsKey(profile.deathClanId)) {
                data.addNpcToClan(profile.uuid, profile.deathClanId);
            }
        }
        if (changed) data.changed();
    }

    /** Pure profile transition, separately testable without starting a Minecraft world. */
    public static boolean respawnIfDue(NpcProfile profile, long now) {
        if (profile == null || profile.alive || profile.respawnAtTick <= 0L
                || now < profile.respawnAtTick) return false;

        String deathDimension = profile.deathDimensionId == null || profile.deathDimensionId.isBlank()
                ? (profile.dimensionId == null || profile.dimensionId.isBlank()
                    ? "minecraft:overworld" : profile.dimensionId)
                : profile.deathDimensionId;
        String homeDimension = profile.homeDimensionId == null || profile.homeDimensionId.isBlank()
                ? deathDimension : profile.homeDimensionId;
        profile.dimensionId = NpcDimensionPolicy.normalizeDimensionId(deathDimension);

        if (profile.homeBuilt && !profile.virtualHomePending
                && homeDimension.equals(deathDimension)) {
            int radius = switch (profile.homeTier) {
                case 2 -> 3;
                case 3 -> 4;
                case 4 -> 5;
                default -> 2;
            };
            // Spawn outside the front door, not inside the house or on its roof.
            profile.x = profile.homeX;
            profile.y = profile.homeY + 1;
            profile.z = profile.homeZ + radius + 2;
        } else {
            // A house in another dimension cannot be used as a respawn point.
            profile.x = profile.deathX;
            profile.y = profile.deathY;
            profile.z = profile.deathZ;
        }

        profile.alive = true;
        profile.health = 20;
        profile.hunger = 100;
        profile.lastFoodTick = now;
        profile.foodClockInitialized = true;
        profile.lastSimTick = now;
        profile.lastStarvationTick = -1L;
        profile.respawnAtTick = 0L;
        profile.respawnCount++;
        profile.activeTask = "idle";
        profile.activeTaskSince = 0L;
        profile.combatTargetId = "";
        profile.combatTargetHealth = -1.0F;
        profile.combatTargetDistanceSquared = -1.0D;
        profile.combatLastProgressTick = 0L;
        profile.lastThreatTick = now;
        profile.activeTaskDeadline = 0L;
        if (profile.taskCooldowns != null) profile.taskCooldowns.clear();
        if (profile.taskFailures != null) profile.taskFailures.clear();
        profile.clanId = "";
        profile.lastAction = "respawned after death #" + profile.deaths;
        return true;
    }
}
