package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Gives each NPC a small tactical decision before committing to an attack.
 * A frontal shield or an opponent's active swing is a bad trade; an exposed
 * opponent or one looking elsewhere creates a better attack window.
 */
public final class NpcCombatAttackTiming {
    private static final String NEXT_MELEE_ATTACK_TICK = "combat_melee_attack_next_tick";

    private NpcCombatAttackTiming() {
    }

    /** Pure decision score exposed for deterministic policy tests. */
    public static int attackWindowScore(NpcProfile profile, boolean npcBlocking,
                                        boolean targetBlocking, boolean targetFacingNpc,
                                        boolean targetSwinging, int targetHealth) {
        int risk = profile == null ? 50 : NpcIndividualStrategy.traits(profile).riskTolerance();
        int score = 55 + (risk - 50) / 4;

        if (npcBlocking) score -= 100;
        if (targetBlocking && targetFacingNpc) score -= 85;
        else if (targetBlocking) score += 10;
        if (targetSwinging) score -= 25 + (100 - risk) / 8;
        if (!targetFacingNpc) score += 8;
        if (targetHealth > 0 && targetHealth <= 3) score += 12;
        if (profile != null && profile.health <= 8 && targetHealth > profile.health) score -= 10;

        return score;
    }

    /** True when a melee strike should wait for a safer opening. */
    public static boolean shouldDelayMeleeAttack(SmartPlayerEntity npc, NpcProfile profile,
                                                  LivingEntity target, long now) {
        if (npc == null || target == null || !target.isAlive()) return false;
        boolean npcBlocking = npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD);
        if (npcBlocking) return true;
        if (profile != null && profile.taskCooldowns != null
                && now < profile.taskCooldowns.getOrDefault(NEXT_MELEE_ATTACK_TICK, 0L)) return true;

        boolean targetBlocking = target.isUsingItem() && target.getUseItem().is(Items.SHIELD);
        Vec3 toNpc = npc.position().subtract(target.position());
        boolean targetFacingNpc = toNpc.lengthSqr() > 1.0E-6D
                && target.getLookAngle().dot(toNpc.normalize()) >= 0.25D;
        // Vanilla does not expose a portable attack-animation accessor on this target type.
        // Treat an engaged, closing opponent as a near-term threat only at contact range.
        boolean targetSwinging = target instanceof Mob mob && mob.getTarget() == npc
                && npc.distanceToSqr(target) <= 9.0D
                && target.getDeltaMovement().lengthSqr() >= 0.04D;
        return attackWindowScore(profile, false, targetBlocking, targetFacingNpc,
                targetSwinging, Math.round(target.getHealth())) < 43;
    }

    /** A bow shot should not be wasted against a raised shield facing the shooter. */
    public static boolean shouldDelayRangedAttack(SmartPlayerEntity npc, NpcProfile profile,
                                                   LivingEntity target) {
        if (npc == null || target == null) return false;
        if (npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD)) return true;
        if (!target.isUsingItem() || !target.getUseItem().is(Items.SHIELD)) return false;

        Vec3 toNpc = npc.position().subtract(target.position());
        return toNpc.lengthSqr() > 1.0E-6D
                && target.getLookAngle().dot(toNpc.normalize()) >= 0.25D;
    }

    /** Called only after vanilla accepted a real melee hit. */
    public static void recordMeleeHit(NpcProfile profile, long now) {
        if (profile == null) return;
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        int caution = (100 - NpcIndividualStrategy.traits(profile).riskTolerance()) / 25;
        profile.taskCooldowns.put(NEXT_MELEE_ATTACK_TICK, now + 5L + caution);
    }
}
