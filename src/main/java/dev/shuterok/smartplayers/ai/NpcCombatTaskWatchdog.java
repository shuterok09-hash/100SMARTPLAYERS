package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;

/** Releases unreachable combat targets when the NPC cannot make measurable combat progress. */
public final class NpcCombatTaskWatchdog {
    private static final String REJECT_PREFIX = "combat_target:";

    private NpcCombatTaskWatchdog() {
    }

    /** Returns true when the target changed or its health was reduced. */
    public static boolean observe(NpcProfile profile, String targetId, float health, long now) {
        if (profile == null || targetId == null || targetId.isBlank() || !Float.isFinite(health)) return false;
        if (!targetId.equals(profile.combatTargetId) || now < profile.combatLastProgressTick) {
            profile.combatTargetId = targetId;
            profile.combatTargetHealth = health;
            profile.combatLastProgressTick = now;
            return true;
        }
        if (health < profile.combatTargetHealth - 0.01F) {
            profile.combatTargetHealth = health;
            profile.combatLastProgressTick = now;
            return true;
        }
        if (health > profile.combatTargetHealth) profile.combatTargetHealth = health;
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
        profile.combatLastProgressTick = 0L;
    }
}
