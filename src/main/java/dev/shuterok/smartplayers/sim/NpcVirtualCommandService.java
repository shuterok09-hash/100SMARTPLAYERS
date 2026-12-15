package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.UUID;

/**
 * Off-screen execution of explicit stay/follow/guard commands.
 * Live commands use NpcCommandActionExecutor; both modes preserve the same command
 * semantics while movement itself remains mode-appropriate.
 */
public final class NpcVirtualCommandService {
    private NpcVirtualCommandService() {
    }

    public static boolean advance(ServerLevel level, NpcProfile profile) {
        String mode = profile.commandMode == null ? "autonomous" : profile.commandMode;
        if ("autonomous".equals(mode) || "stay".equals(mode)) return "stay".equals(mode);

        if ("follow".equals(mode)) {
            try {
                if (profile.commandPlayerId == null || profile.commandPlayerId.isBlank()) {
                    profile.commandMode = "autonomous";
                    return false;
                }
                UUID playerId = UUID.fromString(profile.commandPlayerId);
                var player = level.getServer().getPlayerList().getPlayer(playerId);
                if (player != null && player.level() == level) {
                    profile.commandX = player.blockPosition().getX();
                    profile.commandY = player.blockPosition().getY();
                    profile.commandZ = player.blockPosition().getZ();
                } else if (player != null) {
                    profile.lastAction = "waiting for followed player in another dimension";
                    return true;
                }
            } catch (IllegalArgumentException | NullPointerException exception) {
                profile.commandMode = "autonomous";
                return false;
            }
        }

        if ("follow".equals(mode) || "guard".equals(mode)) {
            int dx = profile.commandX - profile.x;
            int dz = profile.commandZ - profile.z;
            long distanceSquared = (long) dx * dx + (long) dz * dz;
            int radius = "guard".equals(mode) ? profile.commandRadius : 4;
            if (distanceSquared > (long) radius * radius) {
                profile.x = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.x, profile.commandX, 2));
                profile.z = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.z, profile.commandZ, 2));
                if (level.hasChunkAt(new BlockPos(profile.x, profile.y, profile.z))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, profile.x, profile.z);
                }
            }
            profile.lastAction = "follow".equals(mode) ? "following player" : "guarding location";
            return true;
        }

        profile.commandMode = "autonomous";
        return false;
    }

    private static int moveTowards(int current, int target, int step) {
        int delta = target - current;
        if (Math.abs(delta) <= step) return target;
        return current + Integer.signum(delta) * step;
    }
}
