package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcLootTable;
import dev.shuterok.smartplayers.sim.NpcResourceLedger;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Executes the physical part of gathering after the planner has selected a resource.
 *
 * Resource discovery and strategic dependency selection stay in the planner for now;
 * this executor owns travel, visible mining work, real block drops, XP and tool wear.
 */
public final class NpcResourceActionExecutor {
    private static final int CHOP_TICKS = 6;
    private static final long TARGET_RETRY_TICKS = 200L;
    private static final long TASK_TIMEOUT = 1_200L;

    private NpcResourceActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String goalId,
            BlockPos target
    ) {
        if (target == null) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "no resource target was selected");
        }
        if (level == null || npc == null || profile == null || data == null
                || !level.hasChunkAt(target)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.FAILED,
                    null, "resource action context or target is unavailable");
        }

        long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
        long deadlineAt = profile.activeTaskDeadline > issuedAt
                ? profile.activeTaskDeadline : now + TASK_TIMEOUT;
        NpcActionExecutor.ActionContract contract = new NpcActionExecutor.ActionContract(
                goalId == null || goalId.isBlank() ? "resource_gather" : goalId,
                target, issuedAt, deadlineAt, 2.25D, 1.0D);

        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToBlock(
                level, npc, profile, target, contract.speed());
        if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
            rejectCurrentTarget(npc, profile, data, target, now,
                    "resource is unreachable; skipping it and searching for another");
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "rejected an unreachable resource and kept the gathering goal");
        }
        if (route != NpcPathfindingEngine.NavigationResult.ARRIVED) {
            NpcTaskPlanner.renew(profile, now, TASK_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "travelling to resource worksite");
        }

        npc.resetNavigationProgress();
        npc.getNavigation().stop();
        npc.getLookControl().setLookAt(target.getX() + 0.5D,
                target.getY() + 0.5D, target.getZ() + 0.5D);
        npc.swingForAttack(InteractionHand.MAIN_HAND);
        if (npc.incrementChoppingTicks() < CHOP_TICKS) {
            NpcTaskPlanner.renew(profile, now, TASK_TIMEOUT);
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "performing visible mining work");
        }

        boolean descentBlock = NpcResourceTargetPlanner.isNetherDescentBlockTarget(level, npc, target, profile);
        BlockState state = level.getBlockState(target);
        String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (!level.destroyBlock(target, false)) {
            rejectCurrentTarget(npc, profile, data, target, now,
                    "could not harvest " + blockId + "; searching for another resource");
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                    contract, "block could not be harvested; trying another resource");
        }

        NpcResourceLedger.recordPhysicalBlockHarvest(data, profile, blockId, now);
        RandomSource dropRandom = RandomSource.create(level.getSeed() ^ now ^ target.asLong());
        NpcLootCollection.collectOrDrop(level, target, profile,
                NpcLootTable.dropsForBlock(blockId, dropRandom));
        NpcExperienceProgression.grantForBlock(profile, blockId, dropRandom);
        NpcTaskPlanner.complete(profile);
        data.addNpcCoins(profile.uuid, NpcLootTable.coinReward(blockId));
        profile.lastAction = descentBlock
                ? "cleared a real Nether block for the safe ancient-debris staircase"
                : "gathered " + blockId;
        if ("minecraft:ancient_debris".equals(blockId) && profile.structureSites != null) {
            profile.structureSites.remove("nether_ancient_debris_target");
        }

        damageTool(npc, profile);
        LiveNpcBrain.craftTools(profile);
        LiveNpcBrain.equipTool(npc, profile);
        npc.setTargetLog(null);
        npc.setNextResourceSearch(now + 1L);
        data.changed();
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.COMPLETED,
                contract, "harvested " + blockId + " and collected its real drops");
    }

    private static void rejectCurrentTarget(SmartPlayerEntity npc, NpcProfile profile,
                                             SmartPlayersSavedData data, BlockPos target,
                                             long now, String reason) {
        npc.rejectTargetLog(target, now + TARGET_RETRY_TICKS);
        npc.getNavigation().stop();
        npc.resetNavigationProgress();
        npc.setTargetLog(null);
        npc.setNextResourceSearch(now + 1L);
        profile.lastAction = reason;
        NpcTaskPlanner.renew(profile, now, TASK_TIMEOUT);
        data.changed();
    }

    private static void damageTool(SmartPlayerEntity npc, NpcProfile profile) {
        if (profile.equippedTool == null || profile.equippedTool.isBlank()) return;
        boolean broke = NpcToolCrafting.damageTool(profile);
        if (broke) {
            npc.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            return;
        }
        ItemStack held = npc.getMainHandItem();
        int maximum = held.getMaxDamage();
        if (maximum > 0) {
            held.setDamageValue(Math.min(maximum - 1, profile.equippedToolDamage));
            profile.equippedToolData = NpcStoredStack.encodeSingle(held,
                    ((ServerLevel) npc.level()).registryAccess());
        }
    }
}
