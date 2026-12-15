package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import dev.shuterok.smartplayers.ai.NpcDimensionPolicy;
import dev.shuterok.smartplayers.ai.NpcToolCrafting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Chooses a bounded physical resource candidate for an off-screen NPC whose region is
 * currently loaded. This planner never creates resources; null means that no suitable
 * real block exists in the inspected region.
 */
public final class NpcVirtualResourceTargetPlanner {
    private NpcVirtualResourceTargetPlanner() {
    }

    public static BlockPos findProfessionResource(ServerLevel level, NpcProfile profile) {
        if (NpcStrategicPlanner.hasIronArmorGoal(profile)) {
            if (NpcStrategicPlanner.needsWoodForPickaxe(profile)
                    || !NpcToolCrafting.hasPickaxeAtTier(profile, 1)) {
                return findNearbyLog(level, profile, 7);
            }
            if (NpcStrategicPlanner.needsCobblestone(profile)) {
                return findNearbyStone(level, profile);
            }
            if (NpcStrategicPlanner.needsIronOre(level, profile)) {
                return NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                        ? findNearbyOreByPath(level, profile, "iron_ore")
                        : findNearbyLog(level, profile, 7);
            }
            if (NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)) {
                return NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                        ? findNearbyOreByPath(level, profile, "coal_ore")
                        : findNearbyLog(level, profile, 7);
            }
        }
        NpcNetherExpedition.preparePortalMaterials(level, null, profile);
        BlockPos portalMaterial = NpcNetherExpedition.findPortalMaterialTarget(
                level, new BlockPos(profile.x, profile.y, profile.z), profile, 8);
        if (portalMaterial != null) return portalMaterial;
        if (profile.equippedTool != null && profile.equippedTool.endsWith("_pickaxe")) {
            if ("miner".equals(profile.profession)) {
                BlockPos ore = findNearbyOre(level, profile);
                if (ore != null) return ore;
            }
            if (NpcSettlementBuilder.needsConstructionStone(profile)) {
                BlockPos stone = findNearbyStone(level, profile);
                if (stone != null) return stone;
            }
        }
        if ("farmer".equals(profile.profession) && profile.hunger <= 70) {
            BlockPos food = findNearbyBerry(level, profile);
            if (food != null) return food;
        }
        // Every play style can gather wood for tools, food and shelter when no preferred resource is nearby.
        return findNearbyLog(level, profile, 7);
    }

    private static BlockPos findNearbyBerry(ServerLevel level, NpcProfile profile) {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    BlockState state = level.getBlockState(candidate);
                    if (state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2) return candidate;
                }
            }
        }
        return null;
    }

    private static BlockPos findNearbyOreByPath(ServerLevel level, NpcProfile profile, String wantedOre) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                int minY = Math.max(level.getMinY() + 1, profile.y - 96);
                int maxY = Math.min(level.getMaxY() - 1, profile.y + 3);
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(candidate)) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(
                            level.getBlockState(candidate).getBlock()).getPath();
                    if (!path.contains(wantedOre)) continue;
                    double distance = candidate.distToCenterSqr(
                            profile.x + 0.5D, profile.y, profile.z + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearbyOre(ServerLevel level, NpcProfile profile) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                int minDy = NpcDimensionPolicy.isNether(profile.dimensionId) ? -48 : -8;
                int maxDy = NpcDimensionPolicy.isNether(profile.dimensionId) ? 8 : 3;
                for (int dy = minDy; dy <= maxDy; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                            || !level.hasChunkAt(candidate)) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(level.getBlockState(candidate).getBlock()).getPath();
                    boolean ancientDebris = "ancient_debris".equals(path);
                    if (!path.endsWith("_ore") && !ancientDebris) continue;
                    if (ancientDebris && NpcToolCrafting.tierOf(profile.equippedTool) < 4) continue;
                    double distance = candidate.distToCenterSqr(profile.x + 0.5D,
                            profile.y, profile.z + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearbyStone(ServerLevel level, NpcProfile profile) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -8; dy <= 0; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.STONE)) continue;
                    double distance = candidate.distToCenterSqr(profile.x + 0.5D,
                            profile.y, profile.z + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearbyLog(ServerLevel level, NpcProfile profile, int radius) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)) continue;
                if (!level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                int groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                for (int dy = 0; dy <= 7; dy++) {
                    BlockPos candidate = new BlockPos(x, groundY + dy, z);
                    if (!level.hasChunkAt(candidate)) continue;
                    if (level.getBlockState(candidate).is(BlockTags.LOGS)) {
                        double distance = candidate.distToCenterSqr(
                                profile.x + 0.5D, profile.y, profile.z + 0.5D);
                        if (distance < bestDistance) {
                            best = candidate;
                            bestDistance = distance;
                        }
                    }
                }
            }
        }
        return best;
    }
}
