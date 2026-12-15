package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.ai.NpcDecisionController;
import dev.shuterok.smartplayers.ai.NpcDecisionTrace;
import dev.shuterok.smartplayers.ai.NpcSurvivalGoalPolicy;
import dev.shuterok.smartplayers.ai.NpcVirtualGoalAvailability;
import dev.shuterok.smartplayers.ai.NpcTaskPlanner;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import dev.shuterok.smartplayers.ai.NpcExplorationPlanner;
import dev.shuterok.smartplayers.market.NpcMarketplace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
 
/**
 * Executes the selected goal for an off-screen NPC.
 *
 * Goal availability and utility ranking are shared with the live decision controller.
 * This class owns only virtual-mode effects: abstract work is permitted while the
 * NPC's chunk is unloaded; when the chunk is loaded, resources must exist in the world
 * and the executor never fabricates physical drops.
 */
public final class NpcVirtualActionExecutor {
    private NpcVirtualActionExecutor() {
    }

    /**
     * @return true when this virtual action completed the simulation tick early.
     */
    public static boolean execute(
            ServerLevel level,
            SmartPlayersSavedData data,
            NpcProfile profile,
            RandomSource random,
            long now,
            BlockPos current,
            boolean chunkLoaded
    ) {
        NpcVirtualGoalAvailability goals = NpcVirtualGoalAvailability.capture(
                level, profile, now, chunkLoaded);
        boolean needsFood = goals.needsFood();
        boolean atHomeDimension = goals.atHomeDimension();
        boolean needsStarterHome = goals.needsStarterHome();
        boolean needsFurnishing = goals.needsFurnishing();
        boolean needsHouseUpgrade = goals.needsHouseUpgrade();
        boolean needsFacility = goals.needsFacility();
        boolean constructionInProgress = goals.constructionInProgress();
        BlockPos enchantingWork = goals.enchantingWork();
        boolean needsEnchanting = goals.needsEnchanting();
        BlockPos equipmentWork = goals.equipmentWork();
        boolean needsEquipmentWork = goals.needsEquipmentWork();
        BlockPos furnaceWork = goals.furnaceWork();
        boolean needsSmelting = goals.needsSmelting();
        BlockPos craftingWork = goals.craftingWork();
        boolean needsCrafting = goals.needsCrafting();

        NpcDecisionController.Decision goalDecision = NpcDecisionController.decide(
                profile, now, goals.candidates().toArray(new NpcDecisionController.Candidate[0]));
        NpcDecisionTrace.record(profile, goalDecision, now);
        String selectedTask = goalDecision.taskId();

        boolean foodAction = "food".equals(selectedTask) && needsFood && !chunkLoaded
                && NpcSimulation.simulateVirtualFoodWork(profile, random, now, data, true);

        if ("strategic_progression".equals(selectedTask) && !chunkLoaded) {
            boolean progressed = NpcStrategicPlanner.progressVirtual(data, profile, random, now);
            if (!progressed) NpcExplorationPlanner.advanceVirtual(level, data, profile, now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
            profile.decisions++;
            profile.lastSimTick = now;
            return true;
        }
        boolean starterHomeAction = false;
        boolean starterHomeFailed = false;
        if ("starter_home".equals(selectedTask) && needsStarterHome) {
            starterHomeAction = chunkLoaded
                    ? NpcHouseBuilder.buildNextLive(level, current, profile)
                    : NpcSimulation.planSmallShelter(profile);
            starterHomeFailed = !starterHomeAction;
        }

        boolean enchantingAction = false;
        boolean enchantingTravel = false;
        boolean enchantingFailed = false;
        boolean equipmentAction = false;
        boolean equipmentTravel = false;
        boolean equipmentFailed = false;
        boolean smeltingAction = false;
        boolean smeltingTravel = false;
        boolean smeltingFailed = false;
        boolean craftingAction = false;
        boolean craftingTravel = false;
        boolean craftingFailed = false;
        if ("enchanting".equals(selectedTask) && needsEnchanting) {
            double dx = profile.x - (enchantingWork.getX() + 0.5D);
            double dz = profile.z - (enchantingWork.getZ() + 0.5D);
            if (dx * dx + dz * dz <= 4.0D) {
                enchantingAction = NpcEnchantingProgression.enchantAtFacility(level, profile);
                enchantingFailed = !enchantingAction;
            } else {
                int nextX = moveTowards(profile.x, enchantingWork.getX(), 2);
                int nextZ = moveTowards(profile.z, enchantingWork.getZ(), 2);
                enchantingTravel = nextX != profile.x || nextZ != profile.z;
                profile.x = nextX;
                profile.z = nextZ;
                if (level.hasChunkAt(new BlockPos(nextX, profile.y, nextZ))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, nextX, nextZ);
                }
            }
        }

        if ("crafting".equals(selectedTask) && needsCrafting) {
            double dx = profile.x - (craftingWork.getX() + 0.5D);
            double dz = profile.z - (craftingWork.getZ() + 0.5D);
            if (dx * dx + dz * dz <= 4.0D) {
                craftingAction = NpcRecipeCrafting.workAtCraftingTable(level, profile);
                craftingFailed = !craftingAction;
            } else {
                int nextX = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.x, craftingWork.getX(), 2));
                int nextZ = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.z, craftingWork.getZ(), 2));
                craftingTravel = nextX != profile.x || nextZ != profile.z;
                profile.x = nextX;
                profile.z = nextZ;
                if (level.hasChunkAt(new BlockPos(nextX, profile.y, nextZ))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, nextX, nextZ);
                }
            }
        }

        if ("smelting".equals(selectedTask) && needsSmelting) {
            double dx = profile.x - (furnaceWork.getX() + 0.5D);
            double dz = profile.z - (furnaceWork.getZ() + 0.5D);
            if (dx * dx + dz * dz <= 4.0D) {
                smeltingAction = NpcFurnaceProcessing.workAtHomeFurnace(level, profile);
                smeltingFailed = !smeltingAction;
            } else {
                int nextX = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.x, furnaceWork.getX(), 2));
                int nextZ = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.z, furnaceWork.getZ(), 2));
                smeltingTravel = nextX != profile.x || nextZ != profile.z;
                profile.x = nextX;
                profile.z = nextZ;
                if (level.hasChunkAt(new BlockPos(nextX, profile.y, nextZ))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, nextX, nextZ);
                }
            }
        }

        if ("equipment_work".equals(selectedTask) && needsEquipmentWork) {
            double dx = profile.x - (equipmentWork.getX() + 0.5D);
            double dz = profile.z - (equipmentWork.getZ() + 0.5D);
            if (dx * dx + dz * dz <= 4.0D) {
                equipmentAction = NpcEquipmentProgression.workAtFacility(level, profile);
                equipmentFailed = !equipmentAction;
            } else {
                int nextX = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.x, equipmentWork.getX(), 2));
                int nextZ = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.z, equipmentWork.getZ(), 2));
                equipmentTravel = nextX != profile.x || nextZ != profile.z;
                profile.x = nextX;
                profile.z = nextZ;
                if (level.hasChunkAt(new BlockPos(nextX, profile.y, nextZ))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, nextX, nextZ);
                }
            }
        }

        boolean constructionAction = false;
        if ("construction".equals(selectedTask) && constructionInProgress && chunkLoaded) {
            int previousProgress = NpcConstructionManager.progress(profile);
            int previousClearingProgress = profile.constructionClearingProgress;
            String previousPhase = NpcConstructionManager.phase(profile);
            String previousAction = profile.lastAction;
            if (NpcConstructionManager.isHouse(profile)) {
                NpcHouseBuilder.buildNextLive(level, current, profile);
            } else {
                NpcSettlementBuilder.buildNextLive(level, current, profile);
            }
            constructionAction = previousProgress != NpcConstructionManager.progress(profile)
                    || previousClearingProgress != profile.constructionClearingProgress
                    || !previousPhase.equals(NpcConstructionManager.phase(profile))
                    || !java.util.Objects.equals(previousAction, profile.lastAction)
                    && (profile.lastAction.startsWith("clearing natural obstacles")
                    || profile.lastAction.startsWith("started block-by-block"));
        }

        if (chunkLoaded && atHomeDimension) {
            NpcFarming.plantNearby(level, current, profile);
            NpcFarming.createFarmPlot(level, profile);
        }

        boolean furnishingAction = false;
        if ("home_furnishing".equals(selectedTask)
                && profile.homeBuilt && !profile.virtualHomePending && !profile.homeFurnished) {
            furnishingAction = NpcHomeFurnishing.prepareNextItem(profile);
            BlockPos home = new BlockPos(profile.homeX, profile.homeY, profile.homeZ);
            if (!furnishingAction && chunkLoaded && level.hasChunkAt(home)
                    && current.distSqr(home) <= 64.0D
                    && NpcHomeFurnishing.hasPreparedFurniture(profile)) {
                furnishingAction = NpcHomeFurnishing.placeNext(level, profile);
            }
        }

        boolean shelterAction = false;
        if ("house_upgrade".equals(selectedTask) && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0) {
            shelterAction = chunkLoaded
                    ? NpcHouseBuilder.buildNextLive(level, current, profile)
                    : NpcSimulation.planSmallShelter(profile);
        }
        boolean facilityAction = false;
        if ("facility_build".equals(selectedTask) && !shelterAction
                && profile.homeBuilt && profile.homeFurnished && !profile.virtualHomePending) {
            facilityAction = chunkLoaded
                    ? NpcSettlementBuilder.buildNextLive(level, current, profile)
                    : NpcSettlementBuilder.planNextVirtual(profile);
        }
        if (starterHomeAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if (starterHomeFailed) {
            NpcTaskPlanner.fail(profile, now);
            data.changed();
        } else if (foodAction) {
            NpcTaskPlanner.complete(profile);
            data.changed();
        } else if (enchantingAction) {
            NpcTaskPlanner.complete(profile);
            data.changed();
        } else if (enchantingTravel || equipmentTravel || smeltingTravel || craftingTravel) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if (craftingAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if (smeltingAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if (equipmentAction) {
            NpcTaskPlanner.complete(profile);
            data.changed();
        } else if (constructionAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if (furnishingAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if (shelterAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            profile.lastAction = profile.virtualHomePending
                    ? "planned " + profile.homeStyle + " house tier " + profile.homeTier
                    : "built " + profile.homeStyle + " house tier " + profile.homeTier;
        } else if (facilityAction) {
            NpcTaskPlanner.renew(profile, now, 1_200L);
            data.changed();
        } else if ("resource_gather".equals(selectedTask)
                || "strategic_progression".equals(selectedTask)) {
            BlockPos resource = chunkLoaded ? NpcSimulation.findProfessionResource(level, profile) : null;
            if (resource != null) {
                BlockState state = level.getBlockState(resource);
                if ("farmer".equals(profile.profession) && state.is(Blocks.SWEET_BERRY_BUSH)) {
                    int berries = state.getValue(SweetBerryBushBlock.AGE) == 3 ? 2 : 1;
                    level.setBlock(resource, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
                    NpcLootCollection.collectOrDrop(level, resource, profile, "minecraft:sweet_berries", berries);
                    profile.lastAction = "foraged sweet berries";
                } else {
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (level.destroyBlock(resource, false)) {
                        NpcResourceLedger.recordPhysicalBlockHarvest(data, profile, blockId, level.getGameTime());
                        NpcToolCrafting.damageTool(profile);
                        RandomSource dropRandom = RandomSource.create(
                                level.getSeed() ^ level.getGameTime() ^ resource.asLong());
                        NpcLootCollection.collectOrDrop(level, resource, profile,
                                NpcLootTable.dropsForBlock(blockId, dropRandom));
                        NpcExperienceProgression.grantForBlock(profile, blockId, dropRandom);
                        profile.coins = SmartPlayersSavedData.saturatingAdd(
                                profile.coins, NpcLootTable.coinReward(blockId), Long.MAX_VALUE / 2L);
                        profile.lastAction = ("miner".equals(profile.profession) ? "mined " : "gathered ") + blockId;
                    }
                }
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                // A loaded chunk is authoritative: if no real resource was found there,
                // the NPC must not invent drops. Abstract work is only used while its chunk is unloaded.
                int beforeItems = profile.totalItems();
                long beforeCoins = profile.coins;
                int beforeProgress = NpcConstructionManager.progress(profile);
                String previousAction = profile.lastAction;
                if (!chunkLoaded) {
                    NpcSimulation.simulateVirtualWork(profile, random, now, data);
                }
                boolean gathered = profile.totalItems() > beforeItems || profile.coins > beforeCoins
                        || NpcConstructionManager.progress(profile) > beforeProgress
                        || !java.util.Objects.equals(previousAction, profile.lastAction)
                        && profile.lastAction != null
                        && !profile.lastAction.startsWith("scouting")
                        && !profile.lastAction.startsWith("regional resources depleted")
                        && !profile.lastAction.startsWith("local hunting grounds are depleted");
                NpcExplorationPlanner.advanceVirtual(level, data, profile, now);
                if (gathered) NpcTaskPlanner.renew(profile, now, 1_200L);
                else if (profile.lastAction == null || profile.lastAction.isBlank()) profile.lastAction = "exploring";
            }
        } else if ("explore".equals(selectedTask)) {
            NpcExplorationPlanner.advanceVirtual(level, data, profile, now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
        }

        if ("food".equals(selectedTask) && needsFood && !foodAction) {
            NpcTaskPlanner.fail(profile, now);
        }
        if ("enchanting".equals(selectedTask) && enchantingFailed) {
            NpcTaskPlanner.fail(profile, now);
        }
        if ("equipment_work".equals(selectedTask) && equipmentFailed) {
            NpcTaskPlanner.fail(profile, now);
        }
        if ("smelting".equals(selectedTask) && smeltingFailed) {
            NpcTaskPlanner.fail(profile, now);
        }
        if ("crafting".equals(selectedTask) && craftingFailed) {
            NpcTaskPlanner.fail(profile, now);
        }

        profile.decisions++;
        profile.lastSimTick = now;
        return false;
    }
    private static int moveTowards(int current, int target, int step) {
        int delta = target - current;
        if (Math.abs(delta) <= step) return target;
        return current + Integer.signum(delta) * step;
    }

}
