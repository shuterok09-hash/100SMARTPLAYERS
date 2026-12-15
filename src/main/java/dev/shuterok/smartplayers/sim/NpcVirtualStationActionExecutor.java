package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.ai.NpcVirtualGoalAvailability;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Off-screen execution for workstation tasks.
 *
 * The availability snapshot has already verified the worksite and prerequisites. This
 * service performs one bounded virtual step: work at the station or move the saved
 * profile towards it using the same two-block horizontal travel used by virtual sim.
 */
public final class NpcVirtualStationActionExecutor {
    public record Result(boolean action, boolean travel, boolean failed) {
        public static Result idle() {
            return new Result(false, false, false);
        }
    }

    private NpcVirtualStationActionExecutor() {
    }

    public static Result execute(ServerLevel level, NpcProfile profile,
                                 NpcVirtualGoalAvailability goals, String taskId) {
        if (level == null || profile == null || goals == null) return Result.idle();

        BlockPos worksite = goals.stationWorksite(taskId);
        if (worksite == null || !goals.stationEligible(taskId)) return Result.idle();

        double dx = profile.x - (worksite.getX() + 0.5D);
        double dz = profile.z - (worksite.getZ() + 0.5D);
        if (dx * dx + dz * dz <= 4.0D) {
            boolean worked = perform(level, profile, taskId);
            return new Result(worked, false, !worked);
        }

        boolean clampToWorld = !"enchanting".equals(taskId);
        int nextX = moveTowards(profile.x, worksite.getX(), 2);
        int nextZ = moveTowards(profile.z, worksite.getZ(), 2);
        if (clampToWorld) {
            nextX = NpcDimensionPolicy.clampCoordinate(profile.dimensionId, nextX);
            nextZ = NpcDimensionPolicy.clampCoordinate(profile.dimensionId, nextZ);
        }
        boolean moved = nextX != profile.x || nextZ != profile.z;
        profile.x = nextX;
        profile.z = nextZ;
        if (level.hasChunkAt(new BlockPos(nextX, profile.y, nextZ))) {
            profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, nextX, nextZ);
        }
        return new Result(false, moved, false);
    }

    private static boolean perform(ServerLevel level, NpcProfile profile, String taskId) {
        return switch (taskId) {
            case "enchanting" -> NpcEnchantingProgression.enchantAtFacility(level, profile);
            case "equipment_work" -> NpcEquipmentProgression.workAtFacility(level, profile);
            case "smelting" -> NpcFurnaceProcessing.workAtHomeFurnace(level, profile);
            case "crafting" -> NpcRecipeCrafting.workAtCraftingTable(level, profile);
            default -> false;
        };
    }

    private static int moveTowards(int current, int target, int step) {
        int delta = target - current;
        if (Math.abs(delta) <= step) return target;
        return current + Integer.signum(delta) * step;
    }
}
