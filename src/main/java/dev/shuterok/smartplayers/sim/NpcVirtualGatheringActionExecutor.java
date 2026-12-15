package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.ai.NpcTaskPlanner;
import dev.shuterok.smartplayers.ai.NpcExplorationPlanner;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Executes the resource-gather virtual goal in both world modes.
 *
 * Loaded chunks are authoritative: only a real mature resource block can be harvested.
 * Unloaded chunks use the regional resource ledger and abstract biome/profession rules.
 * The selected goal is completed only after a real harvest; otherwise the executor
 * reports measured progress or allows a bounded exploration fallback.
 */
public final class NpcVirtualGatheringActionExecutor {
    private static final long TASK_TIMEOUT = 1_200L;

    private NpcVirtualGatheringActionExecutor() {
    }

    public static boolean execute(
            ServerLevel level,
            SmartPlayersSavedData data,
            NpcProfile profile,
            RandomSource random,
            long now,
            BlockPos current,
            String selectedTask,
            boolean chunkLoaded
    ) {
        if (!"resource_gather".equals(selectedTask)
                && !"strategic_progression".equals(selectedTask)) return false;

        boolean harvested = false;
        int beforeItems = profile.totalItems();
        long beforeCoins = profile.coins;
        int beforeProgress = NpcConstructionManager.progress(profile);
        String previousAction = profile.lastAction;

        if (chunkLoaded) {
            BlockPos resource = NpcVirtualResourceTargetPlanner.findProfessionResource(level, profile);
            if (resource != null) {
                BlockState state = level.getBlockState(resource);
                if ("farmer".equals(profile.profession) && state.is(Blocks.SWEET_BERRY_BUSH)) {
                    int berries = state.getValue(SweetBerryBushBlock.AGE) == 3 ? 2 : 1;
                    level.setBlock(resource, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
                    NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, now);
                    NpcLootCollection.collectOrDrop(
                            level, resource, profile, "minecraft:sweet_berries", berries);
                    profile.lastAction = "foraged sweet berries";
                    harvested = true;
                } else {
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (level.destroyBlock(resource, false)) {
                        NpcResourceLedger.recordPhysicalBlockHarvest(data, profile, blockId, now);
                        NpcToolCrafting.damageTool(profile);
                        RandomSource dropRandom = RandomSource.create(
                                level.getSeed() ^ now ^ resource.asLong());
                        NpcLootCollection.collectOrDrop(level, resource, profile,
                                NpcLootTable.dropsForBlock(blockId, dropRandom));
                        NpcExperienceProgression.grantForBlock(profile, blockId, dropRandom);
                        profile.coins = SmartPlayersSavedData.saturatingAdd(
                                profile.coins, NpcLootTable.coinReward(blockId), Long.MAX_VALUE / 2L);
                        profile.lastAction = ("miner".equals(profile.profession) ? "mined " : "gathered ")
                                + blockId;
                        harvested = true;
                    }
                }
            }
        } else {
            NpcVirtualResourceService.simulateVirtualWork(profile, random, now, data);
        }

        if (harvested) {
            NpcTaskPlanner.complete(profile);
            data.changed();
            return true;
        }

        boolean progressed = profile.totalItems() > beforeItems
                || profile.coins > beforeCoins
                || NpcConstructionManager.progress(profile) > beforeProgress
                || (!java.util.Objects.equals(previousAction, profile.lastAction)
                && profile.lastAction != null
                && !profile.lastAction.startsWith("scouting")
                && !profile.lastAction.startsWith("regional resources depleted")
                && !profile.lastAction.startsWith("local hunting grounds are depleted"));

        NpcExplorationPlanner.advanceVirtual(level, data, profile, now);
        if (progressed) NpcTaskPlanner.renew(profile, now, TASK_TIMEOUT);
        else if (profile.lastAction == null || profile.lastAction.isBlank()) profile.lastAction = "exploring";
        return true;
    }
}
