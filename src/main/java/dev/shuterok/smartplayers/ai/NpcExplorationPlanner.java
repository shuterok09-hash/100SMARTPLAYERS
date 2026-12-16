package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcBiomeResources;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcResourceLedger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;

import java.util.Map;

/**
 * Utility-driven scouting for physical and off-screen NPCs.
 * Live candidates are accepted only in naturally loaded chunks and only when vanilla
 * navigation can reach them. Virtual candidates use the world's uncached biome source.
 */
public final class NpcExplorationPlanner {
    private static final int[][] DIRECTIONS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final long TARGET_LIFETIME = 2_400L;
    private static final long VISIT_MEMORY_TICKS = 24_000L;

    private NpcExplorationPlanner() {
    }

    /** Testable, bounded summary of a candidate area. */
    public record Survey(int logs, int ironOre, int coalOre, int stone,
                         int food, int sugarCane, int pathNodes, int danger,
                         int distance, boolean recentlyVisited, boolean newBiome,
                         int biomeRisk) {
    }

    /**
     * Scores a region by actual current demand, route cost, danger and exploration
     * novelty. A nearby but empty/risky region can lose to a useful reachable region.
     */
    public static int scoreSurvey(NpcProfile profile, Survey survey) {
        if (profile == null || survey == null) return Integer.MIN_VALUE;
        int score = 4;
        boolean ironPlan = NpcStrategicPlanner.hasIronArmorGoal(profile);
        if (ironPlan) {
            if (NpcStrategicPlanner.needsCobblestone(profile)) score += survey.stone() * 12;
            if (NpcStrategicPlanner.needsIronOre(null, profile)) score += survey.ironOre() * 15;
            // Coal is a useful future dependency throughout the iron plan, including
            // when raw iron is currently sitting in the furnace rather than the inventory.
            score += survey.coalOre() * 7;
            if (profile.countItem("minecraft:raw_iron") > 0
                    || profile.countItem("minecraft:iron_ingot") > 0) score += survey.coalOre() * 4;
            if (NpcStrategicPlanner.needsWoodForPickaxe(profile)
                    || NpcStrategicPlanner.requiredPickaxeTier(profile) == 1) score += survey.logs() * 8;
        } else {
            score += survey.logs() * ("lumberjack".equals(profile.profession) ? 7 : 3);
            score += survey.stone() * ("builder".equals(profile.profession) ? 5 : 2);
            score += (survey.ironOre() + survey.coalOre())
                    * ("miner".equals(profile.profession) ? 7 : 2);
            score += survey.sugarCane() * (NpcRecipeCraftingNeedsSugar(profile) ? 5 : 1);
        }

        if (profile.hunger <= 70) score += survey.food() * 8;
        if ("farmer".equals(profile.profession)) score += survey.food() * 2;
        if ("miner".equals(profile.profession)) score += (survey.ironOre() + survey.coalOre()) * 2;
        if ("builder".equals(profile.profession)) score += survey.logs() + survey.stone() * 2;
        if (survey.newBiome()) {
            score += 6 + NpcIndividualStrategy.explorationNoveltyBonus(profile);
        }

        // Personal reserve preference changes resource attraction without assigning
        // jobs to a group: every NPC scores the same region from its own needs.
        score += survey.logs() * ((NpcIndividualStrategy.resourceReserve(profile) - 50) / 25);
        score -= survey.pathNodes() * 2;
        score -= survey.distance() / 3;
        score -= NpcIndividualStrategy.dangerPenalty(profile, survey.danger());
        score -= NpcIndividualStrategy.biomeRiskPenalty(profile, survey.biomeRisk());
        if (survey.recentlyVisited()) score -= 35;
        return score;
    }

    private static boolean NpcRecipeCraftingNeedsSugar(NpcProfile profile) {
        return dev.shuterok.smartplayers.sim.NpcRecipeCrafting.needsSugarCane(profile);
    }

    /** Plans and follows one useful local scouting destination for a live NPC. */
    public static boolean tickLive(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        if (level == null || npc == null || profile == null) return false;
        long now = level.getGameTime();
        String dimension = level.dimension().identifier().toString();
        BlockPos target = currentTarget(profile, dimension, now);

        if (target != null && !level.hasChunkAt(target)) {
            clearTarget(profile);
            target = null;
        }
        if (target != null) {
            double distance = npc.distanceToSqr(
                    target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D);
            if (distance <= 4.0D) {
                markVisited(profile, dimension, target, biomeAt(level, target), now);
                clearTarget(profile);
                profile.explorationNextScanTick = now + 20L;
                profile.lastAction = "finished scouting a useful area";
                SmartPlayersSavedData.get(level.getServer()).changed();
                return false;
            }

            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, target, 1.0D);
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
                markVisited(profile, dimension, target, biomeAt(level, target), now);
                clearTarget(profile);
                profile.explorationNextScanTick = now + 10L;
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                return false;
            }
            profile.lastAction = "scouting toward useful resources";
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return route == NpcPathfindingEngine.NavigationResult.MOVING
                    || route == NpcPathfindingEngine.NavigationResult.DEFERRED;
        }

        if (now < profile.explorationNextScanTick) return false;
        Candidate best = findBestLiveCandidate(level, npc, profile, now);
        if (best == null) {
            profile.explorationNextScanTick = now + 80L;
            profile.lastAction = "scouting for a safe, reachable area";
            SmartPlayersSavedData.get(level.getServer()).changed();
            return false;
        }

        profile.explorationTargetDimension = dimension;
        profile.explorationTargetX = best.position().getX();
        profile.explorationTargetY = best.position().getY();
        profile.explorationTargetZ = best.position().getZ();
        profile.explorationTargetExpiresAt = now + TARGET_LIFETIME;
        profile.explorationNextScanTick = now + 20L;
        SmartPlayersSavedData.get(level.getServer()).changed();
        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                level, npc, profile, best.position(), 1.0D);
        if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
            markVisited(profile, dimension, best.position(), best.biome(), now);
            clearTarget(profile);
            profile.explorationNextScanTick = now + 20L;
            return false;
        }
        profile.lastAction = "scouting " + biomeName(best.biome()) + " for useful resources";
        NpcTaskPlanner.renew(profile, now, 1_200L);
        return true;
    }

    /** Chooses from a handful of reachable loaded destinations, without loading terrain. */
    private static Candidate findBestLiveCandidate(ServerLevel level, SmartPlayerEntity npc,
                                                   NpcProfile profile, long now) {
        RandomSource random = RandomSource.create(
                level.getSeed() ^ (now / 80L) ^ npc.getUUID().getLeastSignificantBits());
        BlockPos origin = npc.blockPosition();
        Candidate best = null;
        int bestScore = Integer.MIN_VALUE;

        for (int[] direction : DIRECTIONS) {
            int radius = 12 + random.nextInt(9);
            int x = origin.getX() + direction[0] * radius + random.nextInt(5) - 2;
            int z = origin.getZ() + direction[1] * radius + random.nextInt(5) - 2;
            if (!NpcDimensionPolicy.withinTravelBounds(
                    level.dimension().identifier().toString(), x, z)
                    || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;

            int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    x, z);
            BlockPos destination = new BlockPos(x, y, z);
            if (!safeStand(level, destination)) continue;
            Path path = npc.getNavigation().createPath(destination, 0);
            if (path == null || !path.canReach()) continue;

            String biome = biomeAt(level, destination);
            String visitKey = visitKey(level.dimension().identifier().toString(), destination, biome);
            boolean visited = recentlyVisited(profile, visitKey, now);
            Survey survey = surveyLive(level, npc, profile, destination,
                    path.getNodeCount(), (int) Math.sqrt(destination.distSqr(origin)), visited, biome);
            int score = scoreSurvey(profile, survey);
            if (score > bestScore) {
                best = new Candidate(destination, biome);
                bestScore = score;
            }
        }
        return bestScore >= -25 ? best : null;
    }

    private static Survey surveyLive(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
                                     BlockPos center, int pathNodes, int distance,
                                     boolean visited, String biome) {
        int logs = 0, iron = 0, coal = 0, stone = 0, food = 0, cane = 0, hazards = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                // Surface layer: wood, food and safe standing resources.
                for (int dy = -12; dy <= 3; dy += 3) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    var state = level.getBlockState(pos);
                    if (state.is(BlockTags.LOGS)) logs++;
                    if (state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE)
                            || state.is(Blocks.COBBLESTONE)) stone++;
                    if (state.is(Blocks.SUGAR_CANE)) cane++;
                    if (state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2) food++;
                    if (state.getBlock() instanceof CropBlock crop
                            && state.getValue(CropBlock.AGE) >= crop.getMaxAge()) food++;
                    if (state.is(Blocks.LAVA) || state.is(Blocks.MAGMA_BLOCK)
                            || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                            || state.is(Blocks.CACTUS) || state.is(Blocks.POWDER_SNOW)) hazards++;
                }
                // Shallow underground scan samples already-loaded cave/ore layers.
                // Do not request chunks; only score ore that is actually in loaded terrain.
                for (int dy = -48; dy < -12; dy += 4) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.hasChunkAt(pos)) continue;
                    var state = level.getBlockState(pos);
                    if (state.is(Blocks.IRON_ORE) || state.is(Blocks.DEEPSLATE_IRON_ORE)) iron++;
                    if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE)) coal++;
                    if (state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE)) stone++;
                    if (state.is(Blocks.LAVA) || state.is(Blocks.MAGMA_BLOCK)) hazards++;
                }
            }
        }

        AABB threatArea = new AABB(center.getX() - 10.0D, center.getY() - 5.0D, center.getZ() - 10.0D,
                center.getX() + 11.0D, center.getY() + 6.0D, center.getZ() + 11.0D);
        int threats = level.getEntitiesOfClass(Mob.class, threatArea,
                mob -> mob.isAlive() && mob instanceof Enemy).size();
        int risk = biomeRisk(biome) + Math.min(4, hazards) * 7;
        boolean newBiome = !biome.equals(profile.biomeId);
        return new Survey(Math.min(8, logs), Math.min(8, iron), Math.min(8, coal),
                Math.min(8, stone), Math.min(8, food), Math.min(8, cane),
                pathNodes, Math.min(5, threats), distance, visited, newBiome, risk);
    }

    private static boolean safeStand(ServerLevel level, BlockPos feet) {
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())
                || !level.hasChunkAt(feet.below())) return false;
        if (!level.getBlockState(feet).isAir() || !level.getBlockState(feet.above()).isAir()
                || !level.getFluidState(feet).isEmpty()) return false;
        var floor = level.getBlockState(feet.below());
        if (floor.isAir() || !level.getFluidState(feet.below()).isEmpty()) return false;
        return !floor.is(Blocks.MAGMA_BLOCK) && !floor.is(Blocks.CAMPFIRE)
                && !floor.is(Blocks.SOUL_CAMPFIRE) && !floor.is(Blocks.CACTUS)
                && !floor.is(Blocks.POWDER_SNOW) && !floor.is(Blocks.FIRE)
                && !floor.is(Blocks.LAVA);
    }

    /** Off-screen NPCs deliberately travel toward a better biome/region instead of jittering. */
    public static void advanceVirtual(ServerLevel level, SmartPlayersSavedData data,
                                      NpcProfile profile, long now) {
        if (level == null || data == null || profile == null) return;
        String dimension = profile.dimensionId == null ? "minecraft:overworld" : profile.dimensionId;
        BlockPos target = currentTarget(profile, dimension, now);
        if (target == null) {
            if (now < profile.explorationNextScanTick) return;
            target = findBestVirtualCandidate(level, data, profile, now);
            if (target == null) {
                profile.explorationNextScanTick = now + 200L;
                profile.lastAction = "scouting for a resource-rich region";
                return;
            }
            profile.explorationTargetDimension = dimension;
            profile.explorationTargetX = target.getX();
            profile.explorationTargetY = target.getY();
            profile.explorationTargetZ = target.getZ();
            profile.explorationTargetExpiresAt = now + TARGET_LIFETIME;
        }

        int dx = target.getX() - profile.x;
        int dz = target.getZ() - profile.z;
        if (Math.abs(dx) <= 3 && Math.abs(dz) <= 3) {
            String biome = uncachedBiome(level, target.getX(), target.getY(), target.getZ());
            markVisited(profile, dimension, target, biome, now);
            profile.biomeId = uncachedBiome(level, profile.x, profile.y, profile.z);
            clearTarget(profile);
            profile.explorationNextScanTick = now + 40L;
            profile.lastAction = "reached and surveyed " + biomeName(biome);
        } else {
            int nextX = NpcDimensionPolicy.clampCoordinate(dimension,
                    moveTowards(profile.x, target.getX(), 3));
            int nextZ = NpcDimensionPolicy.clampCoordinate(dimension,
                    moveTowards(profile.z, target.getZ(), 3));
            profile.x = nextX;
            profile.z = nextZ;
            profile.biomeId = uncachedBiome(level, nextX, profile.y, nextZ);
            profile.lastAction = "travelling toward resources in " + biomeName(profile.biomeId);
        }
        data.changed();
    }

    private static BlockPos findBestVirtualCandidate(ServerLevel level, SmartPlayersSavedData data,
                                                       NpcProfile profile, long now) {
        RandomSource random = RandomSource.create(level.getSeed() ^ profile.uuid.hashCode() ^ (now / 200L));
        BlockPos origin = new BlockPos(profile.x, profile.y, profile.z);
        BlockPos best = null;
        int bestScore = Integer.MIN_VALUE;
        String dimension = profile.dimensionId == null ? "minecraft:overworld" : profile.dimensionId;
        for (int[] direction : DIRECTIONS) {
            int radius = 32 + random.nextInt(33);
            int x = NpcDimensionPolicy.clampCoordinate(dimension,
                    profile.x + direction[0] * radius + random.nextInt(9) - 4);
            int z = NpcDimensionPolicy.clampCoordinate(dimension,
                    profile.z + direction[1] * radius + random.nextInt(9) - 4);
            String biome = uncachedBiome(level, x, profile.y, z);
            Survey survey = surveyVirtual(data, profile, biome, x, z, now,
                    (int) Math.sqrt(origin.distSqr(new BlockPos(x, profile.y, z))),
                    !biome.equals(profile.biomeId));
            int score = scoreSurvey(profile, survey);
            if (score > bestScore) {
                best = new BlockPos(x, profile.y, z);
                bestScore = score;
            }
        }
        return bestScore >= -25 ? best : null;
    }

    private static Survey surveyVirtual(SmartPlayersSavedData data, NpcProfile profile,
                                        String biome, int x, int z, long now,
                                        int distance, boolean newBiome) {
        int woodStock = NpcResourceLedger.availableAt(data, biome, x, z, "wood", now);
        int oreStock = NpcResourceLedger.availableAt(data, biome, x, z, "ore", now);
        int stoneStock = NpcResourceLedger.availableAt(data, biome, x, z, "stone", now);
        int foodStock = NpcResourceLedger.availableAt(data, biome, x, z, "food", now);
        int logs = Math.min(NpcBiomeResources.resourceCapacity(biome, "wood"), woodStock);
        int iron = 0, coal = 0;
        RandomSource sample = RandomSource.create(data.profiles.size() * 31L
                ^ biome.hashCode() ^ ((long) x << 32) ^ z);
        for (int i = 0; i < 16; i++) {
            String ore = NpcBiomeResources.oreForBiome(biome, profile.y, sample);
            if ("minecraft:raw_iron".equals(ore)) iron++;
            if ("minecraft:coal".equals(ore)) coal++;
        }
        if (oreStock < 16) {
            iron = iron * oreStock / 16;
            coal = coal * oreStock / 16;
        }
        int stone = Math.min(NpcBiomeResources.resourceCapacity(biome, "stone"), stoneStock);
        int food = Math.min(NpcBiomeResources.resourceCapacity(biome, "food"), foodStock);
        int cane = NpcBiomeResources.sugarCaneForBiome(biome).isBlank() ? 0 : 4;
        boolean visited = recentlyVisited(profile,
                visitKey(profile.dimensionId, new BlockPos(x, profile.y, z), biome), now);
        int pathNodes = Math.max(1, distance / 3);
        return new Survey(Math.min(8, logs / 8), iron, coal, Math.min(8, stone / 8),
                Math.min(8, food / 4), cane, pathNodes, 0, distance,
                visited, newBiome, biomeRisk(biome));
    }

    private static String biomeAt(ServerLevel level, BlockPos pos) {
        return level.getBiome(pos).unwrapKey()
                .map(key -> key.identifier().toString()).orElse("minecraft:plains");
    }

    private static String uncachedBiome(ServerLevel level, int x, int y, int z) {
        return level.getUncachedBiome(x, y, z).unwrapKey()
                .map(key -> key.identifier().toString()).orElse("minecraft:plains");
    }

    private static int biomeRisk(String biomeId) {
        String biome = biomeId == null ? "" : biomeId;
        if (biome.contains("deep_dark")) return 36;
        if (biome.contains("basalt_deltas")) return 24;
        if (biome.contains("soul_sand_valley")) return 18;
        if (biome.contains("ocean")) return 8;
        if (biome.contains("dripstone_caves")) return 5;
        return 0;
    }

    private static String biomeName(String biomeId) {
        if (biomeId == null || biomeId.isBlank()) return "nearby area";
        int split = biomeId.indexOf(':');
        return split >= 0 ? biomeId.substring(split + 1).replace('_', ' ') : biomeId;
    }

    private static BlockPos currentTarget(NpcProfile profile, String dimension, long now) {
        if (profile.explorationTargetDimension == null
                || !dimension.equals(profile.explorationTargetDimension)
                || profile.explorationTargetExpiresAt <= now) {
            clearTarget(profile);
            return null;
        }
        return new BlockPos(profile.explorationTargetX,
                profile.explorationTargetY, profile.explorationTargetZ);
    }

    private static void clearTarget(NpcProfile profile) {
        profile.explorationTargetDimension = "";
        profile.explorationTargetExpiresAt = 0L;
    }

    private static void markVisited(NpcProfile profile, String dimension,
                                    BlockPos position, String biome, long now) {
        if (profile.explorationVisitTicks == null) profile.explorationVisitTicks = new java.util.HashMap<>();
        profile.explorationVisitTicks.put(visitKey(dimension, position, biome), now);
        profile.explorationVisitTicks.entrySet().removeIf(entry ->
                entry.getValue() == null || now - entry.getValue() > VISIT_MEMORY_TICKS);
        while (profile.explorationVisitTicks.size() > 32) {
            String oldest = profile.explorationVisitTicks.entrySet().stream()
                    .min(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
            if (oldest == null) break;
            profile.explorationVisitTicks.remove(oldest);
        }
    }

    private static boolean recentlyVisited(NpcProfile profile, String key, long now) {
        if (profile.explorationVisitTicks == null) return false;
        Long visited = profile.explorationVisitTicks.get(key);
        return visited != null && now >= visited && now - visited < VISIT_MEMORY_TICKS;
    }

    private static String visitKey(String dimension, BlockPos pos, String biome) {
        return dimension + "|" + Math.floorDiv(pos.getX(), 32) + "|"
                + Math.floorDiv(pos.getZ(), 32) + "|" + biome;
    }

    private static int moveTowards(int current, int target, int step) {
        if (current < target) return Math.min(target, current + step);
        if (current > target) return Math.max(target, current - step);
        return current;
    }

    private record Candidate(BlockPos position, String biome) {
    }
}
