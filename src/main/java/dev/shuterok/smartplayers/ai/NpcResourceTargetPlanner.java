package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Selects a real block target for the current gathering/strategic task.
 *
 * The planner owns resource discovery and validates whether an existing target remains
 * useful after strategic progression changes. Physical movement and mining are performed
 * by NpcResourceActionExecutor.
 */
public final class NpcResourceTargetPlanner {
    private static final int SEARCH_RADIUS = 12;
    private static final String NETHER_DEBRIS_TARGET_KEY = "nether_ancient_debris_target";
    private static final long REJECTED_TREE_COOLDOWN = 200L;
    private static final int MAX_TREE_ROUTE_PREVIEWS = 5;

    private NpcResourceTargetPlanner() {
    }

    public record Selection(BlockPos target, boolean handled, String reason) {
        public Selection {
            target = target == null ? null : target.immutable();
            reason = reason == null ? "" : reason;
        }
    }

    private record LogSearch(BlockPos target, boolean deferred) {
        private LogSearch {
            target = target == null ? null : target.immutable();
        }
    }

    public static Selection select(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String selectedTask
    ) {
        if (level == null || npc == null || profile == null || data == null) {
            return new Selection(null, true, "resource planning context is incomplete");
        }

        BlockPos target = npc.getTargetLog();
        if (target != null && (!level.hasChunkAt(target)
                || !isTargetResource(level, npc, target, profile))) {
            npc.setTargetLog(null);
            npc.setNextResourceSearch(now);
            target = null;
        }

        if (target == null && now >= npc.getNextResourceSearch()) {
            if ("strategic_progression".equals(selectedTask)) {
                if (NpcStrategicPlanner.needsWoodForPickaxe(profile)
                        || !NpcToolCrafting.hasPickaxeAtTier(profile, 1)) {
                    LogSearch logs = findNearestLog(level, npc, profile, npc.blockPosition(), now);
                    if (logs.deferred()) return deferResourceSearch(profile, data, now);
                    target = logs.target();
                } else if (NpcStrategicPlanner.needsCobblestone(profile)) {
                    target = findNearestStone(level, npc, npc.blockPosition());
                } else if (NpcStrategicPlanner.needsIronOre(level, profile)) {
                    if (NpcToolCrafting.hasPickaxeAtTier(profile, 2)) {
                        target = findNearestOre(level, npc, npc.blockPosition(), profile);
                    } else {
                        LogSearch logs = findNearestLog(level, npc, profile, npc.blockPosition(), now);
                        if (logs.deferred()) return deferResourceSearch(profile, data, now);
                        target = logs.target();
                    }
                } else if (NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)) {
                    if (NpcToolCrafting.hasPickaxeAtTier(profile, 2)) {
                        target = findNearestOre(level, npc, npc.blockPosition(), profile);
                    } else {
                        LogSearch logs = findNearestLog(level, npc, profile, npc.blockPosition(), now);
                        if (logs.deferred()) return deferResourceSearch(profile, data, now);
                        target = logs.target();
                    }
                }
            }

            BlockPos debrisTarget = "strategic_progression".equals(selectedTask) ? null
                    : getOrFindAncientDebrisTarget(level, npc, npc.blockPosition(), profile);
            if (debrisTarget != null) {
                if (npc.blockPosition().getY() > debrisTarget.getY()) {
                    NetherDescentStep descent = findSafeNetherDescentStep(
                            level, npc, npc.blockPosition(), profile, debrisTarget);
                    if (descent == null) {
                        npc.getNavigation().stop();
                        npc.resetNavigationProgress();
                        profile.lastAction = "waiting for a safe loaded Nether descent route to ancient debris";
                        npc.setNextResourceSearch(now + 200L);
                        data.changed();
                        return new Selection(null, true, profile.lastAction);
                    }
                    if (descent.blockToMine() != null) {
                        target = descent.blockToMine();
                    } else {
                        BlockPos landing = descent.feetPosition();
                        Path descentPath = npc.getNavigation().createPath(landing, 0);
                        if (descentPath != null && descentPath.canReach()) {
                            moveToPositionIfNeeded(level, npc, profile, landing, 0.8D);
                            profile.lastAction = "descending a safe spiral staircase toward the located ancient debris";
                            NpcTaskPlanner.renew(profile, now, 1_200L);
                        } else {
                            npc.getNavigation().stop();
                            npc.resetNavigationProgress();
                            profile.lastAction = "waiting for a safe navigable Nether descent step";
                            NpcTaskPlanner.fail(profile, now);
                        }
                        npc.setNextResourceSearch(now + 20L);
                        data.changed();
                        return new Selection(null, true, profile.lastAction);
                    }
                } else {
                    target = debrisTarget;
                }
            }

            if (target == null && !"strategic_progression".equals(selectedTask)
                    && NpcRecipeCrafting.needsSugarCane(profile)) {
                target = findNearestSugarCane(level, npc, npc.blockPosition());
            }
            if (target == null && !"strategic_progression".equals(selectedTask)
                    && NpcRecipeCrafting.needsObsidian(profile)
                    && NpcToolCrafting.canMineObsidian(profile.equippedTool)) {
                target = findNearestObsidian(level, npc.blockPosition());
            }
            if (target == null && NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)
                    && NpcToolCrafting.canMineStone(profile.equippedTool)) {
                target = findNearestOre(level, npc, npc.blockPosition(), profile);
            }
            if (target == null && !"strategic_progression".equals(selectedTask)
                    && NpcRecipeCrafting.needsDiamonds(profile)) {
                if (NpcToolCrafting.canMineDiamondOre(profile.equippedTool)) {
                    target = findNearestOre(level, npc, npc.blockPosition(), profile);
                } else if (NpcRecipeCrafting.needsIronOreForDiamondPickaxe(profile)
                        && NpcToolCrafting.canMineIronOre(profile.equippedTool)) {
                    target = findNearestOre(level, npc, npc.blockPosition(), profile);
                }
            }
            if (target == null && NpcRecipeCrafting.needsCobblestoneForMiningPickaxe(profile)
                    && NpcToolCrafting.canMineStone(profile.equippedTool)) {
                target = findNearestStone(level, npc, npc.blockPosition());
            }
            if (target == null && !"strategic_progression".equals(selectedTask)) {
                target = NpcNetherExpedition.findPortalMaterialTarget(
                        level, npc.blockPosition(), profile, SEARCH_RADIUS);
            }
            if (target == null && !"strategic_progression".equals(selectedTask)) {
                target = "miner".equals(profile.profession)
                        && NpcToolCrafting.isPickaxe(profile.equippedTool)
                        ? findNearestOre(level, npc, npc.blockPosition(), profile) : null;
            }
            if (target == null && !"strategic_progression".equals(selectedTask)
                    && NpcToolCrafting.isPickaxe(profile.equippedTool)
                    && NpcSettlementBuilder.needsConstructionStone(profile)) {
                target = findNearestStone(level, npc, npc.blockPosition());
            }
            if (target == null && !"strategic_progression".equals(selectedTask)) {
                LogSearch logs = findNearestLog(level, npc, profile, npc.blockPosition(), now);
                if (logs.deferred()) return deferResourceSearch(profile, data, now);
                target = logs.target();
            }

            npc.setNextResourceSearch(now + 100L);
            npc.setTargetLog(target);
        }

        return new Selection(target, false,
                target == null ? "no suitable resource was found"
                        : "selected resource target " + target.toShortString());
    }

    private static void moveToPositionIfNeeded(ServerLevel level, SmartPlayerEntity npc,
                                                NpcProfile profile, BlockPos target, double speed) {
        NpcPathfindingEngine.navigateToPosition(level, npc, profile, target, speed);
    }


    private record NetherDescentStep(BlockPos feetPosition, BlockPos blockToMine) { }

    private static boolean isTargetResource(ServerLevel level, SmartPlayerEntity npc,
                                             BlockPos position, NpcProfile profile) {
        BlockState state = level.getBlockState(position);
        if (isNetherDescentBlockTarget(level, npc, position, profile)) return true;
        if (NpcRecipeCrafting.needsSugarCane(profile) && state.is(Blocks.SUGAR_CANE)) return true;
        String resourcePath = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (NpcStrategicPlanner.needsWoodForPickaxe(profile) && state.is(BlockTags.LOGS)) return true;
        if (NpcStrategicPlanner.needsIronOre(level, profile)
                && NpcToolCrafting.canMineIronOre(profile.equippedTool)
                && resourcePath.contains("iron_ore")) return true;
        if (NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)
                && NpcToolCrafting.canMineStone(profile.equippedTool)
                && resourcePath.contains("coal_ore")) return true;
        if (NpcStrategicPlanner.needsCobblestone(profile)
                && NpcToolCrafting.canMineStone(profile.equippedTool)
                && state.is(Blocks.STONE)) return true;

        String toolId = profile.equippedTool;
        if (NpcRecipeCrafting.needsObsidian(profile)
                && NpcToolCrafting.canMineObsidian(toolId)
                && state.is(Blocks.OBSIDIAN)) return true;

        if (NpcToolCrafting.isPickaxe(toolId)) {
            String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            if (NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)
                    && NpcToolCrafting.canMineStone(toolId) && path.contains("coal_ore")) return true;
            if (NpcRecipeCrafting.needsDiamonds(profile)) {
                if (NpcToolCrafting.canMineDiamondOre(toolId) && path.contains("diamond_ore")) return true;
                if (NpcRecipeCrafting.needsIronOreForDiamondPickaxe(profile)
                        && NpcToolCrafting.canMineIronOre(toolId) && path.contains("iron_ore")) return true;
            }
            if (NpcRecipeCrafting.needsCobblestoneForMiningPickaxe(profile)
                    && NpcToolCrafting.canMineStone(toolId) && state.is(Blocks.STONE)) return true;
            if ("miner".equals(profile.profession)
                    && (path.endsWith("_ore") || "ancient_debris".equals(path)
                        || "glowstone".equals(path))
                    && (!"ancient_debris".equals(path)
                        || NpcToolCrafting.tierOf(toolId) >= 4)) return true;
            if (NpcNetherExpedition.needsObsidian(profile)
                    && NpcToolCrafting.canMineObsidian(toolId) && state.is(Blocks.OBSIDIAN)) return true;
            if (NpcNetherExpedition.needsFlint(profile) && state.is(Blocks.GRAVEL)) return true;
            return NpcSettlementBuilder.needsConstructionStone(profile) && state.is(Blocks.STONE);
        }
        return state.is(BlockTags.LOGS)
                && (!NpcStrategicPlanner.hasIronArmorGoal(profile)
                    || NpcStrategicPlanner.needsWoodForPickaxe(profile));
    }

    private static BlockPos findNearestOre(ServerLevel level, SmartPlayerEntity npc,
                                           BlockPos origin, NpcProfile profile) {
        int heldToolTier = NpcToolCrafting.tierOf(profile.equippedTool);
        if (NpcDimensionPolicy.isNether(level.dimension().identifier().toString())
                && heldToolTier >= 4
                && profile.countItem("minecraft:ancient_debris")
                        + profile.countItem("minecraft:netherite_scrap") < 4) {
            BlockPos debris = getOrFindAncientDebrisTarget(level, npc, origin, profile);
            if (debris != null && Math.abs(origin.getY() - debris.getY()) <= 8) return debris;
        }

        boolean needsFuel = NpcFurnaceProcessing.needsCoalForStoredIron(level, profile);
        boolean strategicIronSearch = NpcStrategicPlanner.needsIronOre(level, profile);
        boolean strategicCoalSearch = needsFuel && !strategicIronSearch;
        boolean enchantingDiamondSearch = NpcRecipeCrafting.needsDiamonds(profile);
        boolean verticalResourceSearch = needsFuel || strategicIronSearch || enchantingDiamondSearch;
        int searchRadius = verticalResourceSearch ? 8 : SEARCH_RADIUS;
        // Diamond/iron ore and furnace fuel may be far below a surface NPC. Scan only
        // already-loaded vertical columns, and require a horizontal mining face.
        int minY = verticalResourceSearch
                ? Math.max(level.getMinY() + 1, origin.getY() - 128)
                : Math.max(level.getMinY() + 1, origin.getY() - 8);
        int maxY = Math.min(level.getMaxY() - 1, origin.getY() + 3);

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            for (int dz = -searchRadius; dz <= searchRadius; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(candidate) || !isOre(level.getBlockState(candidate))) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(
                            level.getBlockState(candidate).getBlock()).getPath();

                    if (strategicIronSearch) {
                        if (!path.contains("iron_ore")) continue;
                    } else if (strategicCoalSearch || needsFuel) {
                        if (!path.contains("coal_ore")) continue;
                    } else if (enchantingDiamondSearch) {
                        if (NpcToolCrafting.canMineDiamondOre(profile.equippedTool)) {
                            if (!path.contains("diamond_ore")) continue;
                        } else if (NpcRecipeCrafting.needsIronOreForDiamondPickaxe(profile)
                                && NpcToolCrafting.canMineIronOre(profile.equippedTool)) {
                            if (!path.contains("iron_ore")) continue;
                        } else {
                            continue;
                        }
                    }
                    if (verticalResourceSearch && !hasHorizontalMiningFace(level, candidate)) continue;
                    if ("ancient_debris".equals(path) && heldToolTier < 4) continue;
                    if (npc.isRejectedTargetLog(candidate, level.getGameTime())) continue;
                    double distance = candidate.distToCenterSqr(origin.getX() + 0.5D,
                            origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static boolean hasHorizontalMiningFace(ServerLevel level, BlockPos ore) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos approach = ore.relative(direction);
            if (!level.hasChunkAt(approach) || !level.getBlockState(approach).isAir()) continue;
            if (level.hasChunkAt(approach.above()) && level.getBlockState(approach.above()).isAir()) return true;
        }
        return false;
    }

    private static BlockPos findNearestStone(ServerLevel level, SmartPlayerEntity npc, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -8; dy <= 0; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate) || !level.getBlockState(candidate).is(Blocks.STONE)
                            || npc.isRejectedTargetLog(candidate, level.getGameTime())) continue;
                    double distance = candidate.distToCenterSqr(origin.getX() + 0.5D,
                            origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static boolean canMineAncientDebris(ServerLevel level, NpcProfile profile) {
        return level != null && profile != null
                && NpcDimensionPolicy.isNether(level.dimension().identifier().toString())
                && "miner".equals(profile.profession)
                && NpcToolCrafting.tierOf(profile.equippedTool) >= 4
                && profile.countItem("minecraft:netherite_upgrade_smithing_template") > 0
                && profile.countItem("minecraft:ancient_debris")
                        + profile.countItem("minecraft:netherite_scrap") < 4;
    }

    private static BlockPos readCachedAncientDebrisTarget(ServerLevel level, NpcProfile profile,
                                                          BlockPos origin) {
        if (profile == null || profile.structureSites == null) return null;
        String encoded = profile.structureSites.get(NETHER_DEBRIS_TARGET_KEY);
        if (encoded == null || encoded.isBlank()) return null;
        try {
            String[] parts = encoded.split("\\|", -1);
            if (parts.length != 3) throw new IllegalArgumentException("Invalid debris position");
            BlockPos target = new BlockPos(
                    Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            long dx = (long) origin.getX() - target.getX();
            long dz = (long) origin.getZ() - target.getZ();
            if (!NpcDimensionPolicy.withinTravelBounds(
                    NpcDimensionPolicy.NETHER, target.getX(), target.getZ())
                    || dx * dx + dz * dz > (SEARCH_RADIUS + 2L) * (SEARCH_RADIUS + 2L)
                    || !level.hasChunkAt(target)
                    || !level.getBlockState(target).is(Blocks.ANCIENT_DEBRIS)) {
                clearCachedAncientDebrisTarget(profile);
                return null;
            }
            return target.immutable();
        } catch (RuntimeException exception) {
            clearCachedAncientDebrisTarget(profile);
            return null;
        }
    }

    private static void writeCachedAncientDebrisTarget(NpcProfile profile, BlockPos target) {
        if (profile.structureSites == null) profile.structureSites = new java.util.HashMap<>();
        profile.structureSites.put(NETHER_DEBRIS_TARGET_KEY,
                target.getX() + "|" + target.getY() + "|" + target.getZ());
    }

    private static void clearCachedAncientDebrisTarget(NpcProfile profile) {
        if (profile != null && profile.structureSites != null) {
            profile.structureSites.remove(NETHER_DEBRIS_TARGET_KEY);
        }
    }

    private static BlockPos getOrFindAncientDebrisTarget(ServerLevel level, SmartPlayerEntity npc,
                                                         BlockPos origin, NpcProfile profile) {
        if (!canMineAncientDebris(level, profile) || origin == null
                || !NpcDimensionPolicy.withinTravelBounds(
                        NpcDimensionPolicy.NETHER, origin.getX(), origin.getZ())) {
            clearCachedAncientDebrisTarget(profile);
            return null;
        }
        BlockPos cached = readCachedAncientDebrisTarget(level, profile, origin);
        if (cached != null) return cached;
        BlockPos found = findNearestAncientDebris(level, npc, origin);
        if (found != null) writeCachedAncientDebrisTarget(profile, found);
        return found;
    }

    private static boolean needsAncientDebrisDescent(ServerLevel level, SmartPlayerEntity npc,
                                                     BlockPos origin, NpcProfile profile,
                                                     BlockPos debrisTarget) {
        if (!canMineAncientDebris(level, profile) || npc == null || origin == null
                || debrisTarget == null || origin.getY() <= debrisTarget.getY()
                || !NpcDimensionPolicy.withinTravelBounds(
                        NpcDimensionPolicy.NETHER, origin.getX(), origin.getZ())
                || !level.hasChunkAt(origin) || !level.hasChunkAt(origin.below())
                || !level.hasChunkAt(debrisTarget)
                || !level.getBlockState(debrisTarget).is(Blocks.ANCIENT_DEBRIS)) return false;
        BlockPos currentFloor = origin.below();
        BlockState support = level.getBlockState(currentFloor);
        return support.isFaceSturdy(level, currentFloor, Direction.UP)
                && level.getFluidState(currentFloor).isEmpty()
                && !isNetherDescentHazard(support);
    }

    private static NetherDescentStep findSafeNetherDescentStep(ServerLevel level,
                                                                SmartPlayerEntity npc,
                                                                BlockPos origin,
                                                                NpcProfile profile,
                                                                BlockPos debrisTarget) {
        if (!needsAncientDebrisDescent(level, npc, origin, profile, debrisTarget)) return null;

        Direction[] spiral = {Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.NORTH};
        int preferred = Math.floorMod(origin.getY(), spiral.length);
        for (int offset = 0; offset < spiral.length; offset++) {
            Direction direction = spiral[(preferred + offset) % spiral.length];
            BlockPos feet = origin.relative(direction).below();
            BlockPos head = feet.above();
            BlockPos floor = feet.below();

            if (!NpcDimensionPolicy.withinTravelBounds(
                    NpcDimensionPolicy.NETHER, feet.getX(), feet.getZ())
                    || !level.hasChunkAt(feet) || !level.hasChunkAt(head)
                    || !level.hasChunkAt(floor)
                    || !level.getWorldBorder().isWithinBounds(feet)
                    || !level.getWorldBorder().isWithinBounds(head)
                    || !level.getWorldBorder().isWithinBounds(floor)) continue;

            BlockState floorState = level.getBlockState(floor);
            if (!floorState.isFaceSturdy(level, floor, Direction.UP)
                    || !level.getFluidState(floor).isEmpty()
                    || isNetherDescentHazard(floorState)) continue;

            BlockState feetState = level.getBlockState(feet);
            BlockState headState = level.getBlockState(head);
            if (!isSafeNetherDescentCell(level, feet, feetState)
                    || !isSafeNetherDescentCell(level, head, headState)) continue;

            boolean safeSides = true;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (side == direction || side == direction.getOpposite()) continue;
                BlockPos sideFeet = feet.relative(side);
                BlockPos sideHead = head.relative(side);
                if (!level.hasChunkAt(sideFeet) || !level.hasChunkAt(sideHead)
                        || isNetherDescentHazard(level.getBlockState(sideFeet))
                        || isNetherDescentHazard(level.getBlockState(sideHead))
                        || !level.getFluidState(sideFeet).isEmpty()
                        || !level.getFluidState(sideHead).isEmpty()) {
                    safeSides = false;
                    break;
                }
            }
            if (!safeSides) continue;

            if (!headState.isAir()) return new NetherDescentStep(feet.immutable(), head.immutable());
            if (!feetState.isAir()) return new NetherDescentStep(feet.immutable(), feet.immutable());
            return new NetherDescentStep(feet.immutable(), null);
        }
        return null;
    }

    public static BlockPos findSafeNetherDescentTarget(ServerLevel level, SmartPlayerEntity npc,
                                                       BlockPos origin, NpcProfile profile) {
        BlockPos debrisTarget = findNearestAncientDebris(level, npc, origin);
        NetherDescentStep step = findSafeNetherDescentStep(
                level, npc, origin, profile, debrisTarget);
        return step == null ? null : step.blockToMine();
    }

    public static BlockPos findSafeNetherDescentPosition(ServerLevel level, SmartPlayerEntity npc,
                                                         BlockPos origin, NpcProfile profile) {
        BlockPos debrisTarget = findNearestAncientDebris(level, npc, origin);
        NetherDescentStep step = findSafeNetherDescentStep(
                level, npc, origin, profile, debrisTarget);
        return step == null || step.blockToMine() != null ? null : step.feetPosition();
    }

    static boolean isNetherDescentBlockTarget(ServerLevel level, SmartPlayerEntity npc,
                                                      BlockPos position, NpcProfile profile) {
        BlockPos debrisTarget = readCachedAncientDebrisTarget(
                level, profile, npc.blockPosition());
        NetherDescentStep step = findSafeNetherDescentStep(
                level, npc, npc.blockPosition(), profile, debrisTarget);
        return step != null && step.blockToMine() != null
                && step.blockToMine().equals(position);
    }

    private static boolean isSafeNetherDescentCell(ServerLevel level, BlockPos position,
                                                   BlockState state) {
        if (!level.getFluidState(position).isEmpty() || isNetherDescentHazard(state)) return false;
        if (state.isAir()) return true;
        return state.is(Blocks.NETHERRACK) || state.is(Blocks.BASALT)
                || state.is(Blocks.BLACKSTONE) || state.is(Blocks.SOUL_SAND)
                || state.is(Blocks.SOUL_SOIL) || state.is(Blocks.NETHER_QUARTZ_ORE)
                || state.is(Blocks.NETHER_GOLD_ORE) || state.is(Blocks.GLOWSTONE);
    }

    private static boolean isNetherDescentHazard(BlockState state) {
        return state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.LAVA);
    }

    private static BlockPos findNearestAncientDebris(ServerLevel level, SmartPlayerEntity npc,
                                                     BlockPos origin) {
        int minY = Math.max(level.getMinY() + 1, 8);
        int maxY = Math.min(level.getMaxY() - 2, 24);
        if (minY > maxY) return null;

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        NpcDimensionPolicy.NETHER, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.ANCIENT_DEBRIS)
                            || npc.isRejectedTargetLog(candidate, level.getGameTime())) continue;
                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isOre(BlockState state) {
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return path.endsWith("_ore") || path.equals("ancient_debris") || path.equals("glowstone");
    }

    private static BlockPos findNearestSugarCane(ServerLevel level, SmartPlayerEntity npc,
                                                   BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -3; dy <= 8; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.SUGAR_CANE)) continue;
                    BlockPos base = candidate;
                    for (int height = 0; height < 16; height++) {
                        BlockPos below = base.below();
                        if (!level.hasChunkAt(below)
                                || !level.getBlockState(below).is(Blocks.SUGAR_CANE)) break;
                        base = below;
                    }
                    if (npc.isRejectedTargetLog(base, level.getGameTime())) continue;
                    double distance = base.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = base;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearestObsidian(ServerLevel level, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        int minY = Math.max(level.getMinY() + 1, origin.getY() - 128);
        int maxY = Math.min(level.getMaxY() - 1, origin.getY() + 4);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.OBSIDIAN)
                            || !hasHorizontalMiningFace(level, candidate)) continue;
                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static LogSearch findNearestLog(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile, BlockPos origin, long now) {
        // First collect and rank distinct tree trunks cheaply. A tree is not accepted
        // merely because its log is close: the route planner must find a real worksite.
        java.util.Map<BlockPos, Double> candidates = new java.util.HashMap<>();
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;

                for (int dy = -3; dy <= 8; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(BlockTags.LOGS)) continue;
                    // Work from the lowest connected trunk block instead of chasing leaves or the crown.
                    BlockPos trunk = candidate;
                    for (int depth = 0; depth < 64; depth++) {
                        BlockPos below = trunk.below();
                        if (!level.hasChunkAt(below)
                                || !level.getBlockState(below).is(BlockTags.LOGS)) break;
                        trunk = below;
                    }
                    if (npc.isRejectedTargetLog(trunk, now)) continue;
                    double distance = trunk.distToCenterSqr(origin.getX() + 0.5D,
                            origin.getY(), origin.getZ() + 0.5D);
                    candidates.merge(trunk.immutable(), distance, Math::min);
                }
            }
        }

        java.util.List<java.util.Map.Entry<BlockPos, Double>> ranked =
                new java.util.ArrayList<>(candidates.entrySet());
        ranked.sort(java.util.Map.Entry.<BlockPos, Double>comparingByValue()
                .thenComparingLong(entry -> entry.getKey().asLong()));

        // Evaluate a bounded shortlist by actual A* route cost, not straight-line distance.
        // A budget deferral is not a failed route and must never reject a real tree.
        BlockPos bestTarget = null;
        double bestScore = Double.MAX_VALUE;
        int checked = 0;
        for (java.util.Map.Entry<BlockPos, Double> candidate : ranked) {
            if (checked >= MAX_TREE_ROUTE_PREVIEWS) break;
            checked++;
            NpcPathfindingEngine.RoutePreviewResult result =
                    NpcPathfindingEngine.previewRouteResult(level, npc, profile, candidate.getKey());
            if (result.deferred()) {
                return new LogSearch(bestTarget, bestTarget == null);
            }
            if (!result.reachable()) {
                npc.rejectTargetLog(candidate.getKey(), now + REJECTED_TREE_COOLDOWN);
                continue;
            }

            NpcPathfindingEngine.RoutePreview route = result.preview();
            double score = route.totalCost() + candidate.getValue() * 0.02D;
            if (score < bestScore
                    || (Double.compare(score, bestScore) == 0
                        && (bestTarget == null || candidate.getKey().asLong() < bestTarget.asLong()))) {
                bestScore = score;
                bestTarget = candidate.getKey();
            }
        }

        if (bestTarget != null) return new LogSearch(bestTarget, false);
        return new LogSearch(null, checked < ranked.size());
    }

    private static Selection deferResourceSearch(NpcProfile profile,
                                                  SmartPlayersSavedData data, long now) {
        String reason = "waiting for the shared A* pathfinding budget before selecting a tree";
        NpcTaskPlanner.renew(profile, now, 1_200L);
        profile.lastAction = reason;
        data.changed();
        return new Selection(null, true, reason);
    }
}
