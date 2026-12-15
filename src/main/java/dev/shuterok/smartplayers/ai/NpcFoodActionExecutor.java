package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcFarming;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcResourceLedger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Executes the survival food-gathering objective independently of the live brain.
 * A food task is only completed after a real, still-mature crop or berry bush is harvested.
 */
public final class NpcFoodActionExecutor {
    private static final int SEARCH_RADIUS = 12;
    private static final long ACTION_TIMEOUT = 1_200L;
    private static final long REJECTED_SOURCE_COOLDOWN = 200L;
    private static final int MAX_ROUTE_PREVIEWS_PER_TICK = 4;
    private static final double ROUTE_DISTANCE_TIE_BREAKER = 0.02D;

    private record FoodCandidate(BlockPos position, double distanceSquared) { }

    private record FoodSourceSelection(BlockPos target, boolean deferred) { }

    private NpcFoodActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String goalId,
            boolean eligible
    ) {
        if (!"food".equals(goalId) || !eligible) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "food objective is not selected");
        }
        if (level == null || npc == null || profile == null || data == null) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    null, "food action context is incomplete");
        }

        FoodSourceSelection selection = findNearestFoodSource(level, npc, profile, npc.blockPosition(), now);
        if (selection.deferred()) {
            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    null, "waiting for the shared A* budget before choosing a food source");
        }
        BlockPos source = selection.target();
        if (source == null) {
            fail(profile, data, now, "no reachable mature food source was found");
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    null, "no reachable mature food source was found");
        }

        long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
        long deadlineAt = profile.activeTaskDeadline > issuedAt
                ? profile.activeTaskDeadline : now + ACTION_TIMEOUT;
        NpcActionExecutor.ActionContract contract = new NpcActionExecutor.ActionContract(
                "food", source, issuedAt, deadlineAt, 2.25D, 1.0D);

        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToBlock(
                level, npc, profile, source, contract.speed());
        boolean routeBlocked = route == NpcPathfindingEngine.NavigationResult.BLOCKED;
        boolean navigationStuck = route != NpcPathfindingEngine.NavigationResult.ARRIVED
                && npc.isNavigationStuck(source, now);
        if (routeBlocked || navigationStuck) {
            npc.rejectTargetLog(source, now + REJECTED_SOURCE_COOLDOWN);
            npc.setPathfindingGoal(null);
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            String reason;
            if (routeBlocked) {
                NpcPathfindingEngine.RoutePreviewResult debugPreview =
                        NpcPathfindingEngine.previewRouteResult(level, npc, profile, source);
                String routeDetails = debugPreview.reachable()
                        ? " firstStep=" + debugPreview.preview().firstStep()
                                + " worksite=" + debugPreview.preview().worksite()
                                + " cost=" + debugPreview.preview().totalCost()
                        : " previewDeferred=" + debugPreview.deferred();
                String vanillaDetails = "";
                if (debugPreview.reachable()
                        && debugPreview.preview().firstStep().destination() != null) {
                    var path = npc.getNavigation().createPath(
                            debugPreview.preview().firstStep().destination(), 0);
                    vanillaDetails = " vanillaPath=" + (path == null ? "null"
                            : "reachable=" + path.canReach() + ",nodes=" + path.getNodeCount());
                }
                reason = "food A* execution returned BLOCKED from " + npc.blockPosition()
                        + " toward " + source + routeDetails + vanillaDetails;
            } else {
                reason = "food navigation made no approach progress from " + npc.blockPosition()
                        + " toward " + source;
            }
            fail(profile, data, now, reason);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    contract, reason);
        }
        if (route != NpcPathfindingEngine.NavigationResult.ARRIVED) {
            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "travelling to a real food-source worksite");
        }

        npc.resetNavigationProgress();
        npc.getNavigation().stop();
        if (!harvestFoodSource(level, source, profile, data)) {
            npc.rejectTargetLog(source, now + REJECTED_SOURCE_COOLDOWN);
            npc.setPathfindingGoal(null);
            fail(profile, data, now, "food source changed before harvest; selecting another source");
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    contract, "food source was no longer harvestable");
        }

        npc.setPathfindingGoal(null);
        NpcTaskPlanner.complete(profile);
        data.changed();
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.COMPLETED,
                contract, "harvested a real mature food source");
    }

    private static FoodSourceSelection findNearestFoodSource(ServerLevel level, SmartPlayerEntity npc,
                                                               NpcProfile profile, BlockPos origin, long now) {
        // Keep following a previously selected crop/berry while it remains valid. This
        // avoids spending a new A* search every tick during a long walk to the same farm.
        BlockPos activeGoal = npc.getPathfindingGoal();
        if (activeGoal != null && level.hasChunkAt(activeGoal)
                && !npc.isRejectedTargetLog(activeGoal, now)
                && isMatureFoodSource(level.getBlockState(activeGoal))) {
            return new FoodSourceSelection(activeGoal.immutable(), false);
        }

        List<FoodCandidate> candidates = new ArrayList<>();
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || npc.isRejectedTargetLog(candidate, now)
                            || !isMatureFoodSource(level.getBlockState(candidate))) continue;

                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    candidates.add(new FoodCandidate(candidate.immutable(), distance));
                }
            }
        }

        candidates.sort(Comparator.comparingDouble(FoodCandidate::distanceSquared)
                .thenComparingLong(candidate -> candidate.position().asLong()));

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        int checked = 0;
        for (FoodCandidate candidate : candidates) {
            if (checked >= MAX_ROUTE_PREVIEWS_PER_TICK) break;
            checked++;

            NpcPathfindingEngine.RoutePreviewResult preview =
                    NpcPathfindingEngine.previewRouteResult(
                            level, npc, profile, candidate.position());
            if (preview.deferred()) {
                // A shared pathfinding budget is temporary pressure, not evidence that
                // this crop is unreachable. Keep a result already proven reachable;
                // otherwise leave the food task active and retry next tick.
                return best == null
                        ? new FoodSourceSelection(null, true)
                        : new FoodSourceSelection(best, false);
            }
            if (!preview.reachable()) {
                npc.rejectTargetLog(candidate.position(), now + REJECTED_SOURCE_COOLDOWN);
                continue;
            }

            double score = preview.preview().totalCost()
                    + candidate.distanceSquared() * ROUTE_DISTANCE_TIE_BREAKER;
            if (score < bestScore
                    || (Double.compare(score, bestScore) == 0
                        && (best == null || candidate.position().asLong() < best.asLong()))) {
                best = candidate.position();
                bestScore = score;
            }
        }

        if (best != null) return new FoodSourceSelection(best, false);
        if (checked < candidates.size()) {
            // The bounded shortlist was exhausted before all remaining sources could be
            // inspected. Retry on the next tick instead of failing a viable food objective.
            return new FoodSourceSelection(null, true);
        }
        return new FoodSourceSelection(null, false);
    }

    private static boolean isMatureFoodSource(BlockState state) {
        return (state.is(Blocks.SWEET_BERRY_BUSH)
                && state.getValue(SweetBerryBushBlock.AGE) >= 2)
                || (state.getBlock() instanceof CropBlock crop
                && state.getValue(CropBlock.AGE) >= crop.getMaxAge());
    }

    private static boolean harvestFoodSource(ServerLevel level, BlockPos position,
                                             NpcProfile profile, SmartPlayersSavedData data) {
        BlockState state = level.getBlockState(position);
        if (state.is(Blocks.SWEET_BERRY_BUSH)) {
            int age = state.getValue(SweetBerryBushBlock.AGE);
            if (age < 2) return false;
            int amount = age == 3 ? 2 : 1;
            level.setBlock(position, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
            NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, level.getGameTime());
            NpcLootCollection.collectOrDrop(level, position, profile, "minecraft:sweet_berries", amount);
            profile.lastAction = "foraged sweet berries";
            return true;
        }

        if (!(state.getBlock() instanceof CropBlock crop)
                || state.getValue(CropBlock.AGE) < crop.getMaxAge()) return false;

        String cropId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        switch (cropId) {
            case "carrots" -> NpcLootCollection.collectOrDrop(
                    level, position, profile, "minecraft:carrot", 2);
            case "potatoes" -> NpcLootCollection.collectOrDrop(
                    level, position, profile, "minecraft:potato", 2);
            case "beetroots" -> {
                NpcLootCollection.collectOrDrop(level, position, profile, "minecraft:beetroot", 1);
                NpcLootCollection.collectOrDrop(level, position, profile, "minecraft:beetroot_seeds", 1);
            }
            case "wheat" -> {
                NpcLootCollection.collectOrDrop(level, position, profile, "minecraft:wheat", 1);
                NpcLootCollection.collectOrDrop(level, position, profile, "minecraft:wheat_seeds", 1);
            }
            default -> {
                // A mature plant outside the supported crop set is not a successful meal.
                return false;
            }
        }

        NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, level.getGameTime());
        level.setBlock(position, Blocks.AIR.defaultBlockState(), 3);
        if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
        NpcFarming.plantAt(level, position, profile);
        profile.lastAction = "harvested " + cropId;
        return true;
    }

    private static void fail(NpcProfile profile, SmartPlayersSavedData data, long now, String reason) {
        NpcTaskPlanner.fail(profile, now);
        profile.lastAction = reason;
        data.changed();
    }
}
