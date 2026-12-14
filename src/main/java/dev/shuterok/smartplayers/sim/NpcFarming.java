package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Replants crops only on real, already-existing farmland in loaded chunks. */
public final class NpcFarming {
    private static final long PLANT_INTERVAL = 80L;

    private NpcFarming() {
    }

    public static String cropBlockForSeed(String itemId) {
        if (itemId == null) return "";
        return switch (itemId) {
            case "minecraft:wheat_seeds" -> "minecraft:wheat";
            case "minecraft:beetroot_seeds" -> "minecraft:beetroots";
            case "minecraft:carrot" -> "minecraft:carrots";
            case "minecraft:potato" -> "minecraft:potatoes";
            default -> "";
        };
    }

    public static boolean plantAt(ServerLevel level, BlockPos cropPos, NpcProfile profile) {
        if (level == null || cropPos == null || profile == null) return false;
        BlockPos soilPos = cropPos.below();
        if (!level.hasChunkAt(cropPos) || !level.hasChunkAt(soilPos)) return false;
        if (!level.getBlockState(cropPos).isAir()
                || !level.getBlockState(soilPos).is(Blocks.FARMLAND)) return false;

        for (String seed : new String[]{
                "minecraft:wheat_seeds", "minecraft:beetroot_seeds",
                "minecraft:carrot", "minecraft:potato"
        }) {
            if (profile.countItem(seed) <= 0) continue;
            BlockState crop = switch (seed) {
                case "minecraft:wheat_seeds" -> Blocks.WHEAT.defaultBlockState();
                case "minecraft:beetroot_seeds" -> Blocks.BEETROOTS.defaultBlockState();
                case "minecraft:carrot" -> Blocks.CARROTS.defaultBlockState();
                case "minecraft:potato" -> Blocks.POTATOES.defaultBlockState();
                default -> Blocks.AIR.defaultBlockState();
            };
            if (crop.isAir() || !profile.takeItem(seed, 1)) continue;
            level.setBlock(cropPos, crop, 3);
            profile.lastAction = "replanted " + cropBlockForSeed(seed);
            return true;
        }
        return false;
    }

    public static boolean plantNearby(ServerLevel level, BlockPos origin, NpcProfile profile) {
        if (level == null || origin == null || profile == null) return false;
        long now = level.getGameTime();
        if (now - profile.lastPlantTick < PLANT_INTERVAL) return false;
        profile.lastPlantTick = now;

        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos soil = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(soil) || !level.getBlockState(soil).is(Blocks.FARMLAND)) continue;
                    if (plantAt(level, soil.above(), profile)) return true;
                }
            }
        }
        return false;
    }
}
