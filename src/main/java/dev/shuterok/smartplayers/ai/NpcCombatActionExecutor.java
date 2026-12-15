package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.piglin.Piglin;

/**
 * Owns live combat decisions after perception/target acquisition.
 *
 * It applies threat evaluation before committing to a fight, handles retreat and
 * combat watchdogs, and lets the ordinary survival planner run when an optional
 * hostile is ignored.
 */
public final class NpcCombatActionExecutor {
    private static final long TARGET_RETRY_TICKS = 1_200L;
    private static final long COMBAT_TIMEOUT_TICKS = 1_200L;
    private static final long RETREAT_TASK_TIMEOUT = 100L;

    private NpcCombatActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now
    ) {
        if (level == null || npc == null || profile == null || data == null) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "combat context is unavailable");
        }

        LivingEntity currentTarget = npc.getTarget();
        if (NpcNetherExpedition.protectsPiglins(profile) && currentTarget instanceof Piglin) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            currentTarget = null;
        }
        if (currentTarget != null && NpcCombatTaskWatchdog.isRejected(
                profile, currentTarget.getUUID().toString(), now)) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            currentTarget = null;
        }

        if (currentTarget == null) NpcTargetAcquisitionService.acquireHostileTarget(level, npc, profile, data);
        currentTarget = npc.getTarget();

        if (currentTarget instanceof Mob hostile && currentTarget instanceof Enemy
                && !NpcCombatEngagement.engageUnclaimedEnemy(npc, hostile)) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            NpcCombatTaskWatchdog.reset(profile);
            profile.lastAction = "left a hostile mob already engaged by another entity";
            data.changed();
            currentTarget = null;
        }

        if (currentTarget instanceof Mob hostileTarget && currentTarget instanceof Enemy) {
            NpcCombatEvaluator.Decision decision =
                    NpcCombatEvaluator.evaluate(level, npc, hostileTarget);
            if (decision == NpcCombatEvaluator.Decision.IGNORE) {
                npc.setTarget(null);
                npc.getNavigation().stop();
                NpcCombatTaskWatchdog.reset(profile);
                profile.lastAction = "ignored a non-urgent hostile and continued the current survival plan";
                currentTarget = null;
            } else if (decision == NpcCombatEvaluator.Decision.RETREAT) {
                retreat(level, npc, profile, data, hostileTarget, now);
                return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                        null, "retreating from a stronger or dangerous hostile");
            }
        }

        if (currentTarget != null) {
            NpcTaskPlanner.activate(profile, "combat", now);
            boolean progress = NpcCombatTaskWatchdog.observe(profile,
                    currentTarget.getUUID().toString(), currentTarget.getHealth(),
                    npc.distanceToSqr(currentTarget), now);
            if (NpcCombatTaskWatchdog.timedOut(profile, now, COMBAT_TIMEOUT_TICKS)) {
                NpcCombatTaskWatchdog.reject(profile,
                        currentTarget.getUUID().toString(), now + TARGET_RETRY_TICKS);
                npc.setTarget(null);
                npc.getNavigation().stop();
                NpcTaskPlanner.fail(profile, now);
                profile.lastAction = "abandoned unreachable combat target " + currentTarget.getName().getString();
                data.changed();
            } else if (progress) {
                NpcTaskPlanner.renew(profile, now, COMBAT_TIMEOUT_TICKS);
            }

            if (npc.getTarget() == currentTarget
                    && NpcRangedCombat.tryFire(level, npc, profile, currentTarget, now)) {
                npc.getNavigation().stop();
                data.changed();
            }
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    null, "combat action is active");
        }

        NpcCombatTaskWatchdog.reset(profile);
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                null, "no combat action is active");
    }

    private static void retreat(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
                                SmartPlayersSavedData data, Mob hostile, long now) {
        BlockPos escape = NpcCombatEvaluator.findRetreatPosition(level, npc, hostile);
        NpcCombatTaskWatchdog.reject(profile, hostile.getUUID().toString(), now + TARGET_RETRY_TICKS);
        npc.setTarget(null);
        npc.setTargetLog(null);
        npc.getNavigation().stop();
        if (escape != null) {
            NpcPathfindingEngine.navigateToPosition(level, npc, profile, escape, 1.2D);
        } else {
            double dx = npc.getX() - hostile.getX();
            double dz = npc.getZ() - hostile.getZ();
            double length = Math.max(0.001D, Math.sqrt(dx * dx + dz * dz));
            npc.getNavigation().moveTo(npc.getX() + dx / length * 6.0D,
                    npc.getY(), npc.getZ() + dz / length * 6.0D, 1.2D);
        }
        NpcTaskPlanner.activate(profile, "retreat", now);
        NpcTaskPlanner.renew(profile, now, RETREAT_TASK_TIMEOUT);
        profile.lastAction = "retreated from a stronger hostile toward safer ground";
        data.changed();
    }
}
