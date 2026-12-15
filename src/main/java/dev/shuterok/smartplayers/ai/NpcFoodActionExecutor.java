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

    private NpcFoodActionExecutor() {
    }

    private record Candidate(BlockPos position, double distanceSquared) {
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

        BlockPos source = findNearestFoodSource(level, npc, npc.blockPosition(), now);
        if (source == null) {
            fail(profile, data, now, "no reachable mature food source was found");
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    null, "no reachable mature food source was found");
        }

        long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
        long deadlineAt = profile.activeTaskDeadline > issuedAt
                ? profile.activeTaskDeadline : now + ACTION_TIMEOUT;
        NpcActionExecutor.ActionContract contract = new NpcActionExecutor.ActionContract(
                "food", source, issuedAt, deadlineAt, 4.0D, 1.0D);

        double distance = npc.distanceToSqr(
                source.getX() + 0.5D, source.getY() + 0.5D, source.getZ() + 0.5D);
        if (distance > contract.arrivalDistanceSquared()) {
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, source, contract.speed());
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED
                    || npc.isNavigationStuck(source, now)) {
                npc.rejectTargetLog(source, now + REJECTED_SOURCE_COOLDOWN);
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                fail(profile, data, now, "changed task after an unreachable food source");
                return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                        contract, "food source is unreachable");
            }

            NpcTaskPlanner.renew(profile, now, ACTION_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "travelling to food source");
        }

        npc.resetNavigationProgress();
        npc.getNavigation().stop();
        if (!harvestFoodSource(level, source, profile, data)) {
            fail(profile, data, now, "food source changed before harvest; selecting another source");
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    contract, "food source was no longer harvestable");
        }

        NpcTaskPlanner.complete(profile);
        data.changed();
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.COMPLETED,
                contract, "harvested a real mature food source");
    }

    private static BlockPos findNearestFoodSource(ServerLevel level, SmartPlayerEntity npc,
                                                   BlockPos origin, long now) {
        List<Candidate> candidates = new ArrayList<>();
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || npc.isRejectedTargetLog(candidate, now)) continue;
                    if (!isMatureFoodSource(level.getBlockState(candidate))) continue;

                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    candidates.add(new Candidate(candidate.immutable(), distance));
                }
            }
        }

        candidates.sort(Comparator.comparingDouble(Candidate::distanceSquared));
        // Limit path previews so food discovery stays bounded when many farms are loaded.
        int checked = 0;
        for (Candidate candidate : candidates) {
            if (checked++ >= 5) break;
            if (NpcPathfindingEngine.previewNextStep(level, npc, profileProxy(npc, level), candidate.position()) != null) {
                return candidate.position();
            }
        }

        // If the route preview budget has no route for nearby crops, let ordinary
        // navigation perform a bounded attempt rather than marking all food unavailable.
        return candidates.isEmpty() ? null : candidates.getFirst().position();
    }

    private static NpcProfile profileProxy(SmartPlayerEntity npc, ServerLevel level) {
        return SmartPlayersSavedData.get(level.getServer()).profile(npc.getUUID().toString());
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
            data.changed();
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
        data.changed();
        return true;
    }

    private static void fail(NpcProfile profile, SmartPlayersSavedData data, long now, String reason) {
        NpcTaskPlanner.fail(profile, now);
        profile.lastAction = reason;
        data.changed();
    }
}
