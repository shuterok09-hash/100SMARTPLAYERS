package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/** Releases unreachable combat targets when the NPC cannot make measurable combat progress. */
public final class NpcCombatTaskWatchdog {
    private static final String REJECT_PREFIX = "combat_target:";

    private NpcCombatTaskWatchdog() {
    }

    /** Backward-compatible health-only observation for callers without an entity position. */
    public static boolean observe(NpcProfile profile, String targetId, float health, long now) {
        return observe(profile, targetId, health, Double.NaN, now);
    }

    /**
     * Returns true when the target changes, takes damage, or gets materially closer.
     * Distance progress prevents a reachable but distant target from timing out while
     * the NPC is still navigating toward it.
     */
    public static boolean observe(NpcProfile profile, String targetId, float health,
                                  double distanceSquared, long now) {
        if (profile == null || targetId == null || targetId.isBlank() || !Float.isFinite(health)) return false;
        boolean hasDistance = Double.isFinite(distanceSquared) && distanceSquared >= 0.0D;
        if (!targetId.equals(profile.combatTargetId) || now < profile.combatLastProgressTick) {
            profile.combatTargetId = targetId;
            profile.combatTargetHealth = health;
            profile.combatTargetDistanceSquared = hasDistance ? distanceSquared : -1.0D;
            profile.combatLastProgressTick = now;
            return true;
        }

        boolean healthProgress = health < profile.combatTargetHealth - 0.01F;
        if (health > profile.combatTargetHealth) profile.combatTargetHealth = health;

        boolean distanceProgress = hasDistance && profile.combatTargetDistanceSquared >= 0.0D
                && distanceSquared <= profile.combatTargetDistanceSquared - 1.0D;
        if (hasDistance) profile.combatTargetDistanceSquared = distanceSquared;

        if (healthProgress || distanceProgress) {
            profile.combatTargetHealth = Math.min(profile.combatTargetHealth, health);
            profile.combatLastProgressTick = now;
            return true;
        }
        return false;
    }

    public static boolean timedOut(NpcProfile profile, long now, long timeoutTicks) {
        if (profile == null || profile.combatTargetId == null || profile.combatTargetId.isBlank()) return false;
        return now >= profile.combatLastProgressTick
                && now - profile.combatLastProgressTick >= Math.max(1L, timeoutTicks);
    }

    public static void reject(NpcProfile profile, String targetId, long retryAt) {
        if (profile == null || targetId == null || targetId.isBlank()) return;
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        profile.taskCooldowns.put(REJECT_PREFIX + targetId, Math.max(0L, retryAt));
        reset(profile);
    }

    public static boolean isRejected(NpcProfile profile, String targetId, long now) {
        if (profile == null || targetId == null || targetId.isBlank() || profile.taskCooldowns == null) return false;
        String key = REJECT_PREFIX + targetId;
        long retryAt = profile.taskCooldowns.getOrDefault(key, 0L);
        if (retryAt <= now) {
            profile.taskCooldowns.remove(key);
            return false;
        }
        return true;
    }

    public static void reset(NpcProfile profile) {
        if (profile == null) return;
        profile.combatTargetId = "";
        profile.combatTargetHealth = -1.0F;
        profile.combatTargetDistanceSquared = -1.0D;
        profile.combatLastProgressTick = 0L;
    }
}
