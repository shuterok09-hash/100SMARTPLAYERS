package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * Executes explicit owner commands before autonomous planning.
 * Commands are control directives, not competing utility goals. A command has a
 * bounded navigation contract: lack of path acceptance/progress can no longer renew
 * the deadline forever.
 */
public final class NpcCommandActionExecutor {
    private static final long COMMAND_TIMEOUT = 1_200L;
    private static final double FOLLOW_RADIUS = 4.0D;
    private static final double COMMAND_SPEED = 1.1D;
    private static final double STAY_ARRIVAL_DISTANCE_SQUARED = 0.25D;

    private NpcCommandActionExecutor() {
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
                    null, "command context is unavailable");
        }

        String mode = profile.commandMode == null ? "autonomous" : profile.commandMode;
        if ("autonomous".equals(mode)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "NPC is in autonomous mode");
        }

        if ("command".equals(profile.activeTask) && profile.activeTaskDeadline > 0L
                && now >= profile.activeTaskDeadline) {
            return abandonCommand(npc, profile, data, now, null,
                    "owner command exceeded its progress deadline");
        }

        if ("stay".equals(mode)) {
            npc.getNavigation().stop();
            npc.setPathfindingGoal(null);
            npc.setCustomNavigationWaypoint(null);
            npc.resetNavigationProgress();
            NpcTaskPlanner.activate(profile, "command", now);
            NpcTaskPlanner.renew(profile, now, COMMAND_TIMEOUT);
            profile.lastAction = "holding position";
            data.changed();
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract(profile, now, "command", npc.blockPosition(),
                            STAY_ARRIVAL_DISTANCE_SQUARED),
                    "holding position under owner command");
        }

        if ("follow".equals(mode) && !updateFollowPosition(level, profile)) {
            NpcTaskPlanner.fail(profile, now);
            profile.lastAction = "invalid follow owner; returning to autonomous mode";
            data.changed();
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "invalid follow owner; autonomous mode restored");
        }

        if ("follow".equals(mode) || "guard".equals(mode)) {
            BlockPos destination = new BlockPos(
                    profile.commandX, profile.commandY, profile.commandZ);
            double distance = npc.distanceToSqr(destination.getX() + 0.5D,
                    destination.getY(), destination.getZ() + 0.5D);
            double radius = "guard".equals(mode)
                    ? Math.max(0, profile.commandRadius) : FOLLOW_RADIUS;
            // navigateToPosition has a 1.5-block terminal tolerance; the command
            // contract must not demand a tighter arrival radius than its navigator.
            double arrivalDistanceSquared = Math.max(2.25D, radius * radius);
            NpcTaskPlanner.activate(profile, "command", now);
            NpcActionExecutor.ActionContract contract = contract(
                    profile, now, "command", destination, arrivalDistanceSquared);

            if (distance <= arrivalDistanceSquared) {
                npc.getNavigation().stop();
                npc.setPathfindingGoal(null);
                npc.setCustomNavigationWaypoint(null);
                npc.resetNavigationProgress();
                NpcTaskPlanner.renew(profile, now, COMMAND_TIMEOUT);
                profile.lastAction = "follow".equals(mode)
                        ? "within follow distance of owner" : "holding guard position";
                data.changed();
                return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                        contract, profile.lastAction);
            }

            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, destination, COMMAND_SPEED);
            boolean stalledWhileDeferred = route == NpcPathfindingEngine.NavigationResult.DEFERRED
                    && npc.isNavigationStuck(destination, now);
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED || stalledWhileDeferred) {
                return abandonCommand(npc, profile, data, now, contract,
                        "could not reach owner command destination " + destination);
            }

            if (route == NpcPathfindingEngine.NavigationResult.DEFERRED) {
                // Do not renew the full deadline: repeated path deferrals must eventually
                // trigger the command watchdog rather than make the owner order immortal.
                profile.lastAction = "waiting for navigation to accept " + mode + " destination";
                data.changed();
                return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                        contract, profile.lastAction);
            }

            NpcTaskPlanner.renew(profile, now, COMMAND_TIMEOUT);
            profile.lastAction = "follow".equals(mode) ? "following player" : "guarding location";
            data.changed();
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, profile.lastAction);
        }

        profile.commandMode = "autonomous";
        NpcTaskPlanner.fail(profile, now);
        profile.lastAction = "unknown command mode; returned to autonomous planning";
        data.changed();
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                null, profile.lastAction);
    }

    private static NpcActionExecutor.Result abandonCommand(
            SmartPlayerEntity npc, NpcProfile profile, SmartPlayersSavedData data,
            long now, NpcActionExecutor.ActionContract contract, String reason) {
        npc.getNavigation().stop();
        npc.setPathfindingGoal(null);
        npc.setCustomNavigationWaypoint(null);
        npc.resetNavigationProgress();
        profile.commandMode = "autonomous";
        NpcTaskPlanner.fail(profile, now);
        profile.lastAction = reason + "; autonomous planning resumed";
        data.changed();
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                contract, profile.lastAction);
    }

    private static NpcActionExecutor.ActionContract contract(
            NpcProfile profile, long now, String goalId,
            BlockPos worksite, double arrivalDistanceSquared) {
        long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
        long deadlineAt = profile.activeTaskDeadline > issuedAt
                ? profile.activeTaskDeadline : now + COMMAND_TIMEOUT;
        return new NpcActionExecutor.ActionContract(
                goalId, worksite, issuedAt, deadlineAt, arrivalDistanceSquared, COMMAND_SPEED);
    }

    private static boolean updateFollowPosition(ServerLevel level, NpcProfile profile) {
        try {
            if (profile.commandPlayerId == null || profile.commandPlayerId.isBlank()) {
                profile.commandMode = "autonomous";
                return false;
            }
            UUID playerId = UUID.fromString(profile.commandPlayerId);
            ServerPlayer leader = level.getServer().getPlayerList().getPlayer(playerId);
            if (leader != null && leader.level() == level) {
                profile.commandX = leader.blockPosition().getX();
                profile.commandY = leader.blockPosition().getY();
                profile.commandZ = leader.blockPosition().getZ();
            }
            return true;
        } catch (IllegalArgumentException | NullPointerException exception) {
            profile.commandMode = "autonomous";
            return false;
        }
    }
}
