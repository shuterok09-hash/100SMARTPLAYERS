package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Real crop planting, harvesting and seed gathering around the NPC's farmstead. */
public final class NpcFarming {
    private static final long PLANT_INTERVAL = 80L;
    private static final long FARM_WORK_INTERVAL = 40L;
    private static final long SEED_GATHER_INTERVAL = 100L;

    private NpcFarming() {}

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

    /** Center of the actual farmstead; legacy farmers without one use their home. */
    public static BlockPos farmCenter(NpcProfile profile) {
        if (profile == null) return null;
        String encoded = profile.structureSites == null ? null : profile.structureSites.get("farmstead");
        if (encoded != null && encoded.startsWith("built|")) {
            try {
                String[] parts = encoded.split("\\|");
                if (parts.length == 4) {
                    return new BlockPos(Integer.parseInt(parts[1]),
                            Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
                }
            } catch (RuntimeException ignored) {
                // Older/corrupt coordinate entries fall back to the saved home.
            }
        }
        return profile.homeBuilt ? new BlockPos(profile.homeX, profile.homeY, profile.homeZ) : null;
    }

    public static boolean plantAt(ServerLevel level, BlockPos cropPos, NpcProfile profile) {
        if (level == null || cropPos == null || profile == null
                || NpcConstructionManager.active(profile)) return false;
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
            profile.lastAction = "planted " + cropBlockForSeed(seed);
            return true;
        }
        return false;
    }

    /** Expands a real farm only where source water and loaded natural soil exist. */
    public static boolean createFarmPlot(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || NpcConstructionManager.active(profile)) return false;
        BlockPos center = farmCenter(profile);
        if (center == null) return false;
        if (profile.equippedTool == null || !profile.equippedTool.endsWith("_hoe")) return false;
        if (!hasSeeds(profile)) return false;
        long now = level.getGameTime();
        if (now - profile.lastFarmTick < 100L) return false;
        profile.lastFarmTick = now;

        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = center.getX() + dx;
                int z = center.getZ() + dz;
                BlockPos probe = new BlockPos(x, center.getY(), z);
                if (!level.getWorldBorder().isWithinBounds(probe) || !level.hasChunkAt(probe)) continue;

                for (int dy = -3; dy <= 6; dy++) {
                    BlockPos soil = new BlockPos(x, center.getY() + dy, z);
                    BlockPos crop = soil.above();
                    if (!level.hasChunkAt(soil) || !level.hasChunkAt(crop)
                            || !level.getWorldBorder().isWithinBounds(soil)
                            || !level.getBlockState(crop).isAir()) continue;

                    BlockState ground = level.getBlockState(soil);
                    if (!ground.is(Blocks.DIRT) && !ground.is(Blocks.GRASS_BLOCK)
                            && !ground.is(Blocks.COARSE_DIRT)) continue;
                    if (!hasNearbySourceWater(level, soil)) continue;

                    level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 3);
                    NpcToolCrafting.damageTool(profile);
                    if (plantAt(level, crop, profile)) {
                        profile.lastAction = "prepared and planted a farm plot";
                    } else {
                        profile.lastAction = "prepared farmland near the farmstead";
                    }
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Works the built farm: mature crops are harvested into the real NPC inventory,
     * and harvested seed crops are replanted from the resulting seed/produce stock.
     */
    /** Standing position immediately outside the farmstead entrance. */
    public static BlockPos workPosition(NpcProfile profile) {
        return NpcSettlementBuilder.facilityWorkPosition(profile, "farmstead");
    }

    /**
     * Whether a real farm operation is due. This is used by the task planner so crops
     * are not modified as an untracked side effect while the NPC is assigned to mining,
     * building, crafting, or another personal objective.
     */
    public static boolean workDue(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !"farmer".equals(profile.profession)
                || NpcConstructionManager.active(profile) || !hasBuiltFarmstead(profile)) return false;
        long now = level.getGameTime();
        if (now - profile.lastFarmWorkTick >= FARM_WORK_INTERVAL) return true;
        if (now - profile.lastPlantTick >= PLANT_INTERVAL && hasSeeds(profile)) return true;
        if (now - profile.lastSeedGatherTick >= SEED_GATHER_INTERVAL
                && !hasSeeds(profile) && profile.canAddItem("minecraft:wheat_seeds", 1)) return true;
        return now - profile.lastFarmTick >= 100L
                && profile.equippedTool != null && profile.equippedTool.endsWith("_hoe")
                && hasSeeds(profile);
    }

    public static boolean workFarm(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !"farmer".equals(profile.profession)
                || NpcConstructionManager.active(profile)) return false;
        BlockPos center = farmCenter(profile);
        if (center == null || !hasBuiltFarmstead(profile)) return false;
        long now = level.getGameTime();
        if (now - profile.lastFarmWorkTick < FARM_WORK_INTERVAL) return false;
        profile.lastFarmWorkTick = now;

        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    BlockPos cropPos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(cropPos)) continue;
                    BlockState state = level.getBlockState(cropPos);
                    if (!(state.getBlock() instanceof CropBlock crop)
                            || state.getValue(CropBlock.AGE) < crop.getMaxAge()) continue;
                    harvestCrop(level, cropPos, state, profile);
                    return true;
                }
            }
        }

        // Replant empty tilled cells before expanding the field.
        if (plantNearby(level, center, profile)) return true;
        return createFarmPlot(level, profile);
    }

    private static void harvestCrop(ServerLevel level, BlockPos cropPos,
                                    BlockState state, NpcProfile profile) {
        String cropId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        RandomSource random = RandomSource.create(level.getSeed() ^ level.getGameTime() ^ cropPos.asLong());
        switch (cropId) {
            case "wheat" -> {
                NpcLootCollection.collectOrDrop(level, cropPos, profile, "minecraft:wheat", 1 + random.nextInt(2));
                NpcLootCollection.collectOrDrop(level, cropPos, profile, "minecraft:wheat_seeds", 1 + random.nextInt(3));
            }
            case "carrots" -> NpcLootCollection.collectOrDrop(
                    level, cropPos, profile, "minecraft:carrot", 1 + random.nextInt(3));
            case "potatoes" -> NpcLootCollection.collectOrDrop(
                    level, cropPos, profile, "minecraft:potato", 1 + random.nextInt(3));
            case "beetroots" -> {
                NpcLootCollection.collectOrDrop(level, cropPos, profile, "minecraft:beetroot", 1);
                NpcLootCollection.collectOrDrop(level, cropPos, profile,
                        "minecraft:beetroot_seeds", 1 + random.nextInt(2));
            }
            default -> { return; }
        }
        level.setBlock(cropPos, Blocks.AIR.defaultBlockState(), 3);
        NpcResourceLedger.recordPhysicalHarvest(
                SmartPlayersSavedData.get(level.getServer()), profile, "farm", 1, level.getGameTime());
        plantAt(level, cropPos, profile);
        profile.lastAction = "harvested and replanted " + cropId + " at the farmstead";
        SmartPlayersSavedData.get(level.getServer()).changed();
    }

    /** Farmers acquire wheat seeds from natural grass rather than receiving free seed stacks. */
    public static boolean gatherSeedsFromGrass(ServerLevel level, BlockPos origin, NpcProfile profile) {
        if (level == null || origin == null || profile == null
                || !"farmer".equals(profile.profession) || hasSeeds(profile)
                || !profile.canAddItem("minecraft:wheat_seeds", 1)
                || NpcConstructionManager.active(profile)) return false;
        long now = level.getGameTime();
        if (now - profile.lastSeedGatherTick < SEED_GATHER_INTERVAL) return false;
        profile.lastSeedGatherTick = now;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());

        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)
                            || data.isPlayerPlacedBlock(level.dimension().identifier().toString(), pos)) continue;
                    BlockState state = level.getBlockState(pos);
                    if (!state.is(Blocks.SHORT_GRASS) && !state.is(Blocks.TALL_GRASS)) continue;
                    if (!level.destroyBlock(pos, false)) continue;
                    NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, now);
                    RandomSource random = RandomSource.create(level.getSeed() ^ now ^ pos.asLong());
                    if (random.nextInt(3) == 0) {
                        profile.addItem("minecraft:wheat_seeds", 1);
                        profile.lastAction = "gathered wheat seeds from natural grass";
                    } else {
                        profile.lastAction = "cleared grass while searching for farm seeds";
                    }
                    data.changed();
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasBuiltFarmstead(NpcProfile profile) {
        return profile.structureSites != null
                && profile.structureSites.getOrDefault("farmstead", "").startsWith("built|");
    }

    private static boolean hasSeeds(NpcProfile profile) {
        return profile.countItem("minecraft:wheat_seeds") > 0
                || profile.countItem("minecraft:beetroot_seeds") > 0
                || profile.countItem("minecraft:carrot") > 0
                || profile.countItem("minecraft:potato") > 0;
    }

    public static boolean hasNearbySourceWater(ServerLevel level, BlockPos soil) {
        if (level == null || soil == null) return false;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos water = soil.offset(dx, dy, dz);
                    if (!level.hasChunkAt(water)) continue;
                    var fluid = level.getFluidState(water);
                    if (!fluid.isEmpty() && fluid.isSource()) return true;
                }
            }
        }
        return false;
    }

    public static boolean plantNearby(ServerLevel level, BlockPos origin, NpcProfile profile) {
        if (level == null || origin == null || profile == null
                || NpcConstructionManager.active(profile)) return false;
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
