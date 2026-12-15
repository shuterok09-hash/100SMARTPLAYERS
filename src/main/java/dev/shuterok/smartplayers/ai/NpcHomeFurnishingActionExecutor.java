package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcShearingTask;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Executes the home-furnishing objective: prepare the next required item, shear wool
 * when necessary, travel back to the house and place one real furniture block.
 *
 * The executor intentionally returns NOT_HANDLED after a failed/temporarily unavailable
 * furnishing substep so the live brain can use its existing fallback task for this tick.
 */
public final class NpcHomeFurnishingActionExecutor {
    private static final long ACTION_TIMEOUT = 1_200L;
    private static final double WORK_RADIUS_SQUARED = 4.0D;
    private static final double TRAVEL_SPEED = 1.0D;

    private NpcHomeFurnishingActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String goalId,
            boolean eligible
    ) {
        if (level == null || npc == null || profile == null || data == null) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    null, "home furnishing action context is incomplete");
        }
        if (!"home_furnishing".equals(goalId) || !eligible
                || !profile.homeBuilt || profile.virtualHomePending || profile.homeFurnished) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "home furnishing is not the selected or feasible task");
        }

        boolean prepared = NpcHomeFurnishing.prepareNextItem(profile);
        if (prepared) {
            data.changed();
            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
        }

        if (NpcHomeFurnishing.needsWool(profile)
                && NpcShearingTask.tick(level, npc, profile)) {
            data.changed();
            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.PROGRESSED,
                    null, "collected wool needed for home furnishing");
        }

        if (!NpcHomeFurnishing.hasPreparedFurniture(profile)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, prepared ? "prepared a furnishing dependency; allowing fallback work"
                            : "no furniture item is ready to place");
        }

        BlockPos worksite = NpcHomeFurnishing.workPosition(profile);
        if (worksite == null || !level.hasChunkAt(worksite)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "home furnishing worksite is not currently loaded");
        }

        long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
        long deadlineAt = profile.activeTaskDeadline > issuedAt
                ? profile.activeTaskDeadline : now + ACTION_TIMEOUT;
        NpcActionExecutor.ActionContract contract = new NpcActionExecutor.ActionContract(
                "home_furnishing", worksite, issuedAt, deadlineAt, WORK_RADIUS_SQUARED, TRAVEL_SPEED);

        double distance = npc.distanceToSqr(
                worksite.getX() + 0.5D, worksite.getY(), worksite.getZ() + 0.5D);
        if (distance > contract.arrivalDistanceSquared()) {
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, worksite, contract.speed());
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED
                    || npc.isNavigationStuck(worksite, now)) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                profile.lastAction = "could not return to home furnishing site; gathering continues";
                NpcTaskPlanner.fail(profile, now);
                data.changed();
                return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                        contract, "home furnishing worksite is unreachable; fallback task may run");
            }

            profile.lastAction = "returning home with prepared furniture";
            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "travelling back to home furnishing site");
        }

        npc.getNavigation().stop();
        npc.resetNavigationProgress();
        if (NpcHomeFurnishing.placeNext(level, profile)) {
            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
            data.changed();
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.PROGRESSED,
                    contract, "placed the next furniture item");
        }

        return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                contract, "furnishing could not advance; fallback task may run");
    }
}
