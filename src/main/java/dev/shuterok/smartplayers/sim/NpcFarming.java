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

    /** Creates one real farmland tile near the NPC's saved home, when water and a hoe are available. */
    public static boolean createFarmPlot(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeBuilt) return false;
        if (profile.equippedTool == null || !profile.equippedTool.endsWith("_hoe")) return false;
        if (!hasSeeds(profile)) return false;
        long now = level.getGameTime();
        if (now - profile.lastFarmTick < 100L) return false;
        profile.lastFarmTick = now;

        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = profile.homeX + dx;
                int z = profile.homeZ + dz;
                if (Math.abs(x) > 498 || Math.abs(z) > 498) continue;
                if (!level.hasChunkAt(new BlockPos(x, profile.homeY, z))) continue;

                int groundY = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
                BlockPos soil = new BlockPos(x, groundY, z);
                BlockPos crop = soil.above();
                if (!level.hasChunkAt(soil) || !level.getBlockState(crop).isAir()) continue;

                BlockState ground = level.getBlockState(soil);
                if (!ground.is(Blocks.DIRT) && !ground.is(Blocks.GRASS_BLOCK)
                        && !ground.is(Blocks.COARSE_DIRT)) continue;
                if (!hasNearbyWater(level, soil)) continue;

                level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 3);
                NpcToolCrafting.damageTool(profile);
                if (plantAt(level, crop, profile)) {
                    profile.lastAction = "tilled farmland and planted crops near home";
                } else {
                    profile.lastAction = "prepared farmland near home";
                }
                return true;
            }
        }
        return false;
    }

    private static boolean hasSeeds(NpcProfile profile) {
        return profile.countItem("minecraft:wheat_seeds") > 0
                || profile.countItem("minecraft:beetroot_seeds") > 0
                || profile.countItem("minecraft:carrot") > 0
                || profile.countItem("minecraft:potato") > 0;
    }

    private static boolean hasNearbyWater(ServerLevel level, BlockPos soil) {
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    if (Math.abs(dx) > 4 || Math.abs(dz) > 4) continue;
                    BlockPos water = soil.offset(dx, dy, dz);
                    if (!level.hasChunkAt(water)) continue;
                    BlockState state = level.getBlockState(water);
                    if (state.is(Blocks.WATER) && state.getFluidState().isSource()) return true;
                }
            }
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
