package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.UUID;

/**
 * Executes explicit owner commands before autonomous planning.
 * Commands are control directives, not competing utility goals.
 */
public final class NpcCommandActionExecutor {
    private static final long COMMAND_TIMEOUT = 1_200L;
    private static final double FOLLOW_RADIUS = 4.0D;
    private static final double COMMAND_SPEED = 1.1D;

    private NpcCommandActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            long now
    ) {
        if (level == null || npc == null || profile == null) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "command context is unavailable");
        }

        String mode = profile.commandMode == null ? "autonomous" : profile.commandMode;
        if ("autonomous".equals(mode)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "NPC is in autonomous mode");
        }

        if ("stay".equals(mode)) {
            npc.getNavigation().stop();
            profile.lastAction = "holding position";
            return handled(profile, now, "holding position");
        }

        if ("follow".equals(mode)) {
            if (!updateFollowPosition(level, profile)) {
                return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                        null, "invalid follow owner; autonomous mode restored");
            }
        }

        if ("follow".equals(mode) || "guard".equals(mode)) {
            double distance = npc.distanceToSqr(profile.commandX + 0.5D,
                    profile.commandY, profile.commandZ + 0.5D);
            double radius = "guard".equals(mode) ? Math.max(0, profile.commandRadius) : FOLLOW_RADIUS;
            if (distance > radius * radius) {
                NpcPathfindingEngine.navigateToPosition(level, npc, profile,
                        new BlockPos(profile.commandX, profile.commandY, profile.commandZ), COMMAND_SPEED);
            } else {
                npc.getNavigation().stop();
            }

            profile.lastAction = "follow".equals(mode) ? "following player" : "guarding location";
            return handled(profile, now, profile.lastAction);
        }

        profile.commandMode = "autonomous";
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                null, "unknown command mode; autonomous mode restored");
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

    private static NpcActionExecutor.Result handled(NpcProfile profile, long now, String reason) {
        NpcTaskPlanner.activate(profile, "command", now);
        NpcTaskPlanner.renew(profile, now, COMMAND_TIMEOUT);
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING, null, reason);
    }
}
