package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.ai.NpcTaskPlanner;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcClanEngine;
import dev.shuterok.smartplayers.sim.NpcConstructionManager;
import dev.shuterok.smartplayers.sim.NpcLootTable;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.sim.NpcFarming;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcEquipmentProgression;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import dev.shuterok.smartplayers.sim.NpcRangedCombat;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import dev.shuterok.smartplayers.sim.NpcShearingTask;
import dev.shuterok.smartplayers.sim.NpcItemPickupPolicy;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import dev.shuterok.smartplayers.sim.NpcSurvivalNeeds;
import dev.shuterok.smartplayers.sim.NpcResourceLedger;
import dev.shuterok.smartplayers.sim.WorldBoundaryWalls;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcNetherChestExploration;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.Holder;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;

public final class LiveNpcBrain {
    private static final int SEARCH_RADIUS = 12;
    private static final int CHOP_TICKS = 6;
    private static final long HUNGER_INTERVAL = 1200L;

    private LiveNpcBrain() {
    }

    public static void tick(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null || !profile.alive) return;

        profile.x = npc.blockPosition().getX();
        profile.y = npc.blockPosition().getY();
        profile.z = npc.blockPosition().getZ();
        profile.dimensionId = level.dimension().identifier().toString();
        profile.biomeId = level.getBiome(npc.blockPosition()).unwrapKey()
                .map(key -> key.identifier().toString()).orElse(profile.biomeId);
        profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));

        if (!npc.isSmartPlayersEquipmentInitialized()) restoreEquipment(npc, profile);
        syncPendingCombatTool(npc, level, profile, data);
        craftFood(profile);
        craftTools(profile);
        equipTool(npc, profile);
        NpcArmorCrafting.craftBestArmor(profile);
        equipArmor(npc, profile);
        npc.setSmartPlayersEquipmentInitialized(true);
        boolean atHomeDimension = NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                level.dimension().identifier().toString());
        if (atHomeDimension) {
            NpcFarming.plantNearby(level, npc.blockPosition(), profile);
            NpcFarming.createFarmPlot(level, profile);
        }
        if (atHomeDimension && "farmer".equals(profile.profession)) {
            BlockPos farmCenter = NpcFarming.farmCenter(profile);
            if (farmCenter != null) NpcFarming.gatherSeedsFromGrass(level, farmCenter, profile);
            NpcFarming.workFarm(level, profile);
        }
        maintainHunger(level, npc, profile);
        long now = level.getGameTime();
        NpcNetherExpedition.preparePortalMaterials(level, npc, profile);
        NpcNetherExpedition.maintainPiglinBarter(level, npc, profile, now);
        LivingEntity currentTarget = npc.getTarget();
        if (NpcNetherExpedition.protectsPiglins(profile) && currentTarget instanceof Piglin) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            currentTarget = null;
        }
        if (currentTarget != null && NpcCombatTaskWatchdog.isRejected(
                profile, currentTarget.getUUID().toString(), now)) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            currentTarget = null;
        }
        if (currentTarget == null) acquireHostileTarget(level, npc, profile, data);
        currentTarget = npc.getTarget();
        if (currentTarget != null) {
            if (currentTarget instanceof Enemy) {
                NpcCombatEngagement.engageUnclaimedEnemy(npc, currentTarget);
            }
            NpcTaskPlanner.activate(profile, "combat", now);
            boolean combatProgress = NpcCombatTaskWatchdog.observe(profile,
                    currentTarget.getUUID().toString(), currentTarget.getHealth(),
                    npc.distanceToSqr(currentTarget), now);
            if (NpcCombatTaskWatchdog.timedOut(profile, now, 1_200L)) {
                NpcCombatTaskWatchdog.reject(profile, currentTarget.getUUID().toString(), now + 1_200L);
                npc.setTarget(null);
                npc.getNavigation().stop();
                NpcTaskPlanner.fail(profile, now);
                profile.lastAction = "abandoned unreachable combat target " + currentTarget.getName().getString();
                data.changed();
            } else if (NpcRangedCombat.tick(level, npc, profile, data, currentTarget, now)) {
                NpcTaskPlanner.renew(profile, now, 1_200L);
            } else if (combatProgress) {
                NpcTaskPlanner.renew(profile, now, 1_200L);
            }
            return;
        }
        NpcCombatTaskWatchdog.reset(profile);
        if (NpcNetherChestExploration.tick(level, npc, profile, data, now)) return;
        if (obeyPlayerCommand(level, npc, profile)) {
            NpcTaskPlanner.activate(profile, "command", now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return;
        }
        if (handleGroundPickup(level, npc, profile, data)) {
            NpcTaskPlanner.activate(profile, "pickup", now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return;
        }

        int foodReserve = "farmer".equals(profile.profession) ? 4 : 2;
        int foodThreshold = "farmer".equals(profile.profession) ? 80 : 65;
        boolean needsFood = profile.hunger < foodThreshold && profile.totalFood() < foodReserve;
        boolean needsFurnishing = atHomeDimension && NpcHomeFurnishing.canProgress(profile);
        boolean needsHouseUpgrade = atHomeDimension && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0;
        boolean needsFacility = atHomeDimension && profile.homeBuilt && profile.homeFurnished
                && !profile.virtualHomePending && !NpcSettlementBuilder.nextFacilityId(profile).isBlank();
        BlockPos enchantingWork = NpcEnchantingProgression.workPosition(profile);
        boolean needsEnchanting = atHomeDimension && NpcEnchantingProgression.canEnchant(profile, level.registryAccess())
                && enchantingWork != null && level.hasChunkAt(enchantingWork);
        BlockPos equipmentWork = NpcEquipmentProgression.workPosition(profile);
        boolean needsEquipmentWork = atHomeDimension && equipmentWork != null
                && level.hasChunkAt(equipmentWork) && NpcEquipmentProgression.canProgress(level, profile);
        BlockPos furnaceWork = NpcHomeFurnishing.furnaceWorkPosition(profile);
        boolean needsSmelting = atHomeDimension && profile.homeFurnished
                && furnaceWork != null && level.hasChunkAt(furnaceWork)
                && NpcFurnaceProcessing.canProgress(level, profile);
        BlockPos craftingWork = NpcRecipeCrafting.workPosition(profile);
        boolean needsCrafting = atHomeDimension && craftingWork != null
                && level.hasChunkAt(craftingWork) && NpcRecipeCrafting.canProgress(level, profile);
        boolean inventoryHasRoom = profile.hasInventorySpace();
        String selectedTask = NpcTaskPlanner.select(profile, now,
                new NpcTaskPlanner.Candidate("food", needsFood ? (profile.hunger <= 20 ? 160 : 92) : -1),
                new NpcTaskPlanner.Candidate("nether_expedition",
                        NpcNetherExpedition.needsExecution(level, profile) ? 138 : -1),
                new NpcTaskPlanner.Candidate("construction",
                        atHomeDimension && (NpcHouseBuilder.isConstructing(profile)
                                || NpcSettlementBuilder.isConstructing(profile)) ? 100 : -1),
                new NpcTaskPlanner.Candidate("home_furnishing", needsFurnishing ? 74 : -1),
                new NpcTaskPlanner.Candidate("house_upgrade", needsHouseUpgrade ? 56 : -1),
                new NpcTaskPlanner.Candidate("smelting", needsSmelting ? 72 : -1),
                new NpcTaskPlanner.Candidate("crafting", needsCrafting ? 70 : -1),
                new NpcTaskPlanner.Candidate("equipment_work", needsEquipmentWork ? 58 : -1),
                new NpcTaskPlanner.Candidate("enchanting", needsEnchanting ? 52 : -1),
                new NpcTaskPlanner.Candidate("facility_build", needsFacility ? 44 : -1),
                new NpcTaskPlanner.Candidate("resource_gather", inventoryHasRoom ? 34 : -1),
                new NpcTaskPlanner.Candidate("explore", 1));

        if ("nether_expedition".equals(selectedTask)
                && NpcNetherExpedition.needsExecution(level, profile)) {
            NpcNetherExpedition.tickLive(level, npc, profile, now);
            data.changed();
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return;
        }

        if ("construction".equals(selectedTask) && atHomeDimension
                && (NpcHouseBuilder.isConstructing(profile) || NpcSettlementBuilder.isConstructing(profile))) {
            handleConstructionWork(level, npc, profile, data);
            return;
        }

        // A completed house is not considered livable until the NPC has crafted and
        // installed its bed, storage, workbench, furnace and lighting from real materials.
        if ("home_furnishing".equals(selectedTask)
                && profile.homeBuilt && !profile.virtualHomePending && !profile.homeFurnished) {
            if (NpcHomeFurnishing.prepareNextItem(profile)) {
                data.changed();
                NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
            }

            if (NpcHomeFurnishing.needsWool(profile)
                    && NpcShearingTask.tick(level, npc, profile)) {
                data.changed();
                NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                return;
            }

            if (NpcHomeFurnishing.hasPreparedFurniture(profile)) {
                BlockPos homeWork = NpcHomeFurnishing.workPosition(profile);
                if (level.hasChunkAt(homeWork)) {
                    double distance = npc.distanceToSqr(
                            homeWork.getX() + 0.5D, homeWork.getY(), homeWork.getZ() + 0.5D);
                    if (distance > 4.0D) {
                        moveToPositionIfNeeded(npc, homeWork, 1.0D);
                        if (npc.isNavigationStuck(homeWork, level.getGameTime())) {
                            npc.getNavigation().stop();
                            npc.resetNavigationProgress();
                            profile.lastAction = "could not return to home furnishing site; gathering continues";
                            NpcTaskPlanner.fail(profile, level.getGameTime());
                        } else {
                            profile.lastAction = "returning home with prepared furniture";
                            NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                            return;
                        }
                    } else {
                        npc.getNavigation().stop();
                        npc.resetNavigationProgress();
                        if (NpcHomeFurnishing.placeNext(level, profile)) {
                            NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                            return;
                        }
                    }
                }
            }
        }

        if ("house_upgrade".equals(selectedTask) && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0) {
            NpcHouseBuilder.buildNextLive(level, npc.blockPosition(), profile);
            if (NpcHouseBuilder.isConstructing(profile)) {
                handleConstructionWork(level, npc, profile, data);
                return;
            }
        }

        if ("facility_build".equals(selectedTask) && profile.homeFurnished && !profile.virtualHomePending
                && !NpcSettlementBuilder.nextFacilityId(profile).isBlank()) {
            NpcSettlementBuilder.buildNextLive(level, npc.blockPosition(), profile);
            if (NpcSettlementBuilder.isConstructing(profile)) {
                handleConstructionWork(level, npc, profile, data);
                return;
            }
        }

        if ("crafting".equals(selectedTask) && needsCrafting) {
            double distance = npc.distanceToSqr(
                    craftingWork.getX() + 0.5D, craftingWork.getY(), craftingWork.getZ() + 0.5D);
            if (distance > 4.0D) {
                moveToPositionIfNeeded(npc, craftingWork, 1.0D);
                if (npc.isNavigationStuck(craftingWork, now)) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                    NpcTaskPlanner.fail(profile, now);
                    profile.lastAction = "could not reach the home crafting table";
                } else {
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                }
                return;
            }
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (NpcRecipeCrafting.workAtCraftingTable(level, profile)) {
                data.changed();
                NpcTaskPlanner.renew(profile, now, 1_200L);
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
        }

        if ("smelting".equals(selectedTask) && needsSmelting) {
            double distance = npc.distanceToSqr(
                    furnaceWork.getX() + 0.5D, furnaceWork.getY(), furnaceWork.getZ() + 0.5D);
            if (distance > 4.0D) {
                moveToPositionIfNeeded(npc, furnaceWork, 1.0D);
                if (npc.isNavigationStuck(furnaceWork, now)) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                    NpcTaskPlanner.fail(profile, now);
                    profile.lastAction = "could not reach the home furnace";
                } else {
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                }
                return;
            }
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (NpcFurnaceProcessing.workAtHomeFurnace(level, profile)) {
                data.changed();
                NpcTaskPlanner.renew(profile, now, 1_200L);
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
        }

        if ("equipment_work".equals(selectedTask) && needsEquipmentWork) {
            double distance = npc.distanceToSqr(
                    equipmentWork.getX() + 0.5D, equipmentWork.getY(), equipmentWork.getZ() + 0.5D);
            if (distance > 4.0D) {
                moveToPositionIfNeeded(npc, equipmentWork, 1.0D);
                if (npc.isNavigationStuck(equipmentWork, now)) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                    NpcTaskPlanner.fail(profile, now);
                    profile.lastAction = "could not reach the smithy";
                } else {
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                }
                return;
            }
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (NpcEquipmentProgression.workAtFacility(level, profile)) {
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
        }

        if ("enchanting".equals(selectedTask) && needsEnchanting) {
            double distance = npc.distanceToSqr(
                    enchantingWork.getX() + 0.5D, enchantingWork.getY(), enchantingWork.getZ() + 0.5D);
            if (distance > 4.0D) {
                moveToPositionIfNeeded(npc, enchantingWork, 1.0D);
                if (npc.isNavigationStuck(enchantingWork, now)) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                    NpcTaskPlanner.fail(profile, now);
                    profile.lastAction = "could not reach the enchanting hall";
                } else {
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                }
                return;
            }
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (NpcEnchantingProgression.enchantAtFacility(level, profile)) {
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
        }

        if ("food".equals(selectedTask) && needsFood) {
            BlockPos foodSource = findNearestFoodSource(level, npc, npc.blockPosition());
            if (foodSource != null) {
                double foodDistance = npc.distanceToSqr(
                        foodSource.getX() + 0.5D, foodSource.getY() + 0.5D, foodSource.getZ() + 0.5D);
                if (foodDistance > 4.0D) {
                    moveToPositionIfNeeded(npc, foodSource, 1.0D);
                    if (npc.isNavigationStuck(foodSource, level.getGameTime())) {
                        npc.rejectTargetLog(foodSource, level.getGameTime() + 200L);
                        npc.getNavigation().stop();
                        npc.resetNavigationProgress();
                        profile.lastAction = "changed task after an unreachable food source";
                        NpcTaskPlanner.fail(profile, level.getGameTime());
                    } else {
                        NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                        return;
                    }
                } else {
                    npc.resetNavigationProgress();
                    npc.getNavigation().stop();
                    gatherFoodSource(level, foodSource, profile, data);
                    NpcTaskPlanner.complete(profile);
                    return;
                }
            } else {
                NpcTaskPlanner.fail(profile, level.getGameTime());
            }
        }

        // Do not break natural blocks when the persistent inventory has no room for drops.
        if (!inventoryHasRoom) {
            npc.setTargetLog(null);
            wanderNearby(level, npc, profile);
            return;
        }

        // Professions are preferences, not job locks: every NPC keeps gathering and surviving.
        BlockPos target = npc.getTargetLog();
        if (target != null && (!level.hasChunkAt(target)
                || !isTargetResource(level, target, level.getBlockState(target), profile, data))) {
            npc.setTargetLog(null);
            target = null;
        }

        if (target == null && level.getGameTime() >= npc.getNextResourceSearch()) {
            target = NpcNetherExpedition.findPortalMaterialTarget(
                    level, npc.blockPosition(), profile, SEARCH_RADIUS);
            if (target == null) target = "miner".equals(profile.profession)
                    && profile.equippedTool != null && profile.equippedTool.endsWith("_pickaxe")
                    ? findNearestOre(level, npc, npc.blockPosition(), profile, data) : null;
            if (target == null && profile.equippedTool != null
                    && profile.equippedTool.endsWith("_pickaxe")
                    && NpcSettlementBuilder.needsConstructionStone(profile)) {
                target = findNearestStone(level, npc, npc.blockPosition());
            }
            if (target == null) target = findNearestLog(level, npc, npc.blockPosition());
            npc.setNextResourceSearch(level.getGameTime() + 100L);
            npc.setTargetLog(target);
        }

        if (target == null) {
            wanderNearby(level, npc, profile);
            return;
        }

        Path activePath = npc.getNavigation().getPath();
        BlockPos approach = activePath != null && !npc.getNavigation().isDone()
                && isAdjacentApproach(activePath.getTarget(), target)
                ? activePath.getTarget() : findReachableApproach(level, npc, target);
        if (approach == null) {
            npc.rejectTargetLog(target, level.getGameTime() + 200L);
            npc.getNavigation().stop();
            npc.setTargetLog(null);
            npc.setNextResourceSearch(level.getGameTime() + 10L);
            profile.lastAction = "looking for an accessible resource";
            NpcTaskPlanner.fail(profile, level.getGameTime());
            return;
        }

        double approachDistance = npc.distanceToSqr(
                approach.getX() + 0.5D, approach.getY(), approach.getZ() + 0.5D);
        double distance = npc.distanceToSqr(target.getX() + 0.5D, target.getY() + 0.5D, target.getZ() + 0.5D);
        if (approachDistance > 2.25D || distance > 4.0D) {
            moveToPositionIfNeeded(npc, approach, 1.0D);
            if (npc.isNavigationStuck(approach, level.getGameTime())) {
                npc.rejectTargetLog(target, level.getGameTime() + 200L);
                npc.getNavigation().stop();
                npc.setTargetLog(null);
                npc.setNextResourceSearch(level.getGameTime() + 10L);
                profile.lastAction = "changed task after a blocked route";
                NpcTaskPlanner.fail(profile, level.getGameTime());
                data.changed();
            } else {
                NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
            }
            return;
        }

        npc.resetNavigationProgress();
        npc.getNavigation().stop();
        int efficiency = toolEnchantmentLevel(level, profile, Enchantments.EFFICIENCY);
        int requiredTicks = Math.max(1, CHOP_TICKS - efficiency);
        if (npc.incrementChoppingTicks() < requiredTicks) return;

        BlockState state = level.getBlockState(target);
        String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (level.destroyBlock(target, false)) {
            NpcResourceLedger.recordPhysicalBlockHarvest(data, profile, blockId, level.getGameTime());
            RandomSource dropRandom = RandomSource.create(
                    level.getSeed() ^ level.getGameTime() ^ target.asLong());
            NpcLootCollection.collectOrDrop(level, target, profile,
                    NpcLootTable.dropsForBlock(blockId, dropRandom,
                            toolEnchantmentLevel(level, profile, Enchantments.FORTUNE),
                            toolEnchantmentLevel(level, profile, Enchantments.SILK_TOUCH) > 0));
            if (toolEnchantmentLevel(level, profile, Enchantments.SILK_TOUCH) == 0) {
                NpcExperienceProgression.grantForBlock(profile, blockId, dropRandom);
            }
            NpcTaskPlanner.complete(profile);
            data.addNpcCoins(profile.uuid, NpcLootTable.coinReward(blockId));
            profile.lastAction = "gathered " + blockId;
            damageTool(npc, profile);
            craftTools(profile);
            equipTool(npc, profile);
            data.changed();
        }
        npc.setTargetLog(null);
    }


    /**
     * The NPC must physically reach the work site. It then clears a handful of natural
     * obstacles or places a handful of blocks; it never completes a structure in one tick.
     */
    private static void handleConstructionWork(ServerLevel level, SmartPlayerEntity npc,
                                                NpcProfile profile, SmartPlayersSavedData data) {
        BlockPos work = NpcHouseBuilder.isConstructing(profile)
                ? NpcHouseBuilder.workPosition(profile)
                : NpcSettlementBuilder.workPosition(profile);
        if (work == null) {
            NpcTaskPlanner.fail(profile, level.getGameTime());
            return;
        }

        double distance = npc.distanceToSqr(work.getX() + 0.5D, work.getY(), work.getZ() + 0.5D);
        if (distance > 4.0D) {
            moveToPositionIfNeeded(npc, work, 1.0D);
            if (npc.isNavigationStuck(work, level.getGameTime())) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                profile.lastAction = "finding another approach to the construction site";
                NpcTaskPlanner.fail(profile, level.getGameTime());
                data.changed();
            } else {
                NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
            }
            return;
        }

        npc.getNavigation().stop();
        npc.resetNavigationProgress();
        int previousProgress = NpcConstructionManager.progress(profile);
        int previousClearingProgress = profile.constructionClearingProgress;
        String previousPhase = NpcConstructionManager.phase(profile);
        if (NpcHouseBuilder.isConstructing(profile)) {
            NpcHouseBuilder.buildNextLive(level, npc.blockPosition(), profile);
        } else {
            NpcSettlementBuilder.buildNextLive(level, npc.blockPosition(), profile);
        }
        boolean progressed = previousProgress != NpcConstructionManager.progress(profile)
                || previousClearingProgress != profile.constructionClearingProgress
                || !previousPhase.equals(NpcConstructionManager.phase(profile));
        if (progressed) NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
        data.changed();
    }

    private static boolean obeyPlayerCommand(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        String mode = profile.commandMode == null ? "autonomous" : profile.commandMode;
        if ("autonomous".equals(mode)) return false;

        if ("stay".equals(mode)) {
            npc.getNavigation().stop();
            profile.lastAction = "holding position";
            return true;
        }

        if ("follow".equals(mode)) {
            try {
                if (profile.commandPlayerId == null || profile.commandPlayerId.isBlank()) {
                    profile.commandMode = "autonomous";
                    return false;
                }
                java.util.UUID playerId = java.util.UUID.fromString(profile.commandPlayerId);
                ServerPlayer leader = level.getServer().getPlayerList().getPlayer(playerId);
                if (leader != null && leader.level() == level) {
                    profile.commandX = leader.blockPosition().getX();
                    profile.commandY = leader.blockPosition().getY();
                    profile.commandZ = leader.blockPosition().getZ();
                }
            } catch (IllegalArgumentException | NullPointerException exception) {
                profile.commandMode = "autonomous";
                return false;
            }
        }

        if ("follow".equals(mode) || "guard".equals(mode)) {
            double distance = npc.distanceToSqr(profile.commandX + 0.5D,
                    profile.commandY, profile.commandZ + 0.5D);
            double radius = "guard".equals(mode) ? profile.commandRadius : 4.0D;
            if (distance > radius * radius) {
                moveToPositionIfNeeded(npc,
                        new BlockPos(profile.commandX, profile.commandY, profile.commandZ), 1.1D);
            } else {
                npc.getNavigation().stop();
            }
            profile.lastAction = "follow".equals(mode) ? "following player" : "guarding location";
            return true;
        }

        profile.commandMode = "autonomous";
        return false;
    }

    private static boolean acquireHostileTarget(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile, SmartPlayersSavedData data) {
        int foodReserve = "hunter".equals(profile.profession) ? 8 : 2;
        boolean shouldHunt = profile.totalFood() < foodReserve
                && ("hunter".equals(profile.profession) || profile.hunger <= 65);
        if (shouldHunt) {
            double huntRadius = "hunter".equals(profile.profession) ? 14.0D : 10.0D;
            for (Animal animal : level.getEntitiesOfClass(Animal.class, npc.getBoundingBox().inflate(huntRadius),
                    candidate -> isHuntable(candidate)
                            && !NpcCombatTaskWatchdog.isRejected(profile,
                                    candidate.getUUID().toString(), level.getGameTime()))) {
                npc.setTarget(animal);
                profile.lastAction = "hunting for food";
                return true;
            }
        }

        if (NpcNetherExpedition.protectsPiglins(profile)
                && NpcDimensionPolicy.isNether(level.dimension().identifier().toString())) {
            Mob hostile = level.getEntitiesOfClass(Mob.class, npc.getBoundingBox().inflate(14.0D),
                    candidate -> isEngageableNetherEnemy(candidate, npc, profile, level.getGameTime()))
                    .stream().min(java.util.Comparator.comparingDouble(npc::distanceToSqr))
                    .orElse(null);
            if (hostile != null) {
                npc.setTarget(hostile);
                profile.lastAction = "engaging a hostile Nether mob: "
                        + BuiltInRegistries.ENTITY_TYPE.getKey(hostile.getType()).getPath();
                return true;
            }
        }

        for (SmartPlayerEntity other : level.getEntitiesOfClass(SmartPlayerEntity.class,
                npc.getBoundingBox().inflate(16.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            NpcProfile otherProfile = data.profile(other.getUUID().toString());
            if (otherProfile != null && NpcClanEngine.isHostileToNpc(data, profile, otherProfile)) {
                npc.setTarget(other);
                profile.lastAction = "fighting " + otherProfile.name;
                return true;
            }
        }

        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class,
                npc.getBoundingBox().inflate(14.0D), candidate -> !NpcCombatTaskWatchdog.isRejected(
                        profile, candidate.getUUID().toString(), level.getGameTime()))) {
            if (NpcClanEngine.isHostileToPlayer(data, profile, player.getUUID())) {
                npc.setTarget(player);
                profile.lastAction = "fighting " + player.getName().getString();
                return true;
            }
        }
        return false;
    }

    private static boolean isEngageableNetherEnemy(Mob candidate, SmartPlayerEntity npc,
                                                     NpcProfile profile, long now) {
        if (candidate == null || !candidate.isAlive() || !(candidate instanceof Enemy)
                || candidate == npc || candidate instanceof Piglin
                || NpcCombatTaskWatchdog.isRejected(profile,
                        candidate.getUUID().toString(), now)) return false;
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType()).getPath();
        // Endermen and peaceful/neutral Piglins are not expedition targets unless already provoked.
        if ("enderman".equals(id)) return false;
        LivingEntity currentTarget = candidate.getTarget();
        return currentTarget == null || currentTarget == npc;
    }


    private static boolean isHuntable(Animal animal) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType()).getPath();
        return !(animal instanceof Enemy) && !animal.isBaby() && ("cow".equals(id) || "mooshroom".equals(id)
                || "pig".equals(id) || "sheep".equals(id)
                || "chicken".equals(id) || "rabbit".equals(id));
    }

    private static void maintainHunger(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        long now = level.getGameTime();
        NpcSurvivalNeeds.advanceHunger(profile, now);

        String eaten = NpcSurvivalNeeds.consumeFood(profile);
        if (!eaten.isBlank()) {
            npc.heal(NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.lastAction = "ate " + eaten;
        }

        int starvationDamage = NpcSurvivalNeeds.advanceStarvation(profile, now);
        if (starvationDamage > 0) {
            npc.hurtServer(level, level.damageSources().starve(), (float) starvationDamage);
        }
        profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));
    }

    private static void craftTools(NpcProfile profile) {
        NpcToolCrafting.craftBestTool(profile);
    }

    private static void equipTool(SmartPlayerEntity npc, NpcProfile profile) {
        npc.setDropChance(EquipmentSlot.MAINHAND, 0.0F);
        ItemStack current = npc.getMainHandItem();
        if (profile.equippedTool == null || profile.equippedTool.isBlank()) {
            if (!current.isEmpty()) npc.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            return;
        }

        ItemStack tool = profile.equippedToolData != null && !profile.equippedToolData.isBlank()
                ? new NpcStoredStack(profile.equippedTool, 1, profile.equippedToolData)
                        .toItemStack(((ServerLevel) npc.level()).registryAccess())
                : createToolStack(profile.equippedTool);
        if (tool.isEmpty()) return;
        int maximum = tool.getMaxDamage();
        if (maximum > 0) tool.setDamageValue(Math.min(maximum - 1, profile.equippedToolDamage));
        boolean sameItem = !current.isEmpty()
                && BuiltInRegistries.ITEM.getKey(current.getItem()).toString().equals(profile.equippedTool);
        if (!sameItem || !ItemStack.matches(current, tool)) {
            npc.setItemSlot(EquipmentSlot.MAINHAND, tool);
        }
    }

    private static ItemStack createToolStack(String toolId) {
        return switch (toolId) {
            case "minecraft:wooden_pickaxe" -> new ItemStack(Items.WOODEN_PICKAXE);
            case "minecraft:stone_pickaxe" -> new ItemStack(Items.STONE_PICKAXE);
            case "minecraft:iron_pickaxe" -> new ItemStack(Items.IRON_PICKAXE);
            case "minecraft:diamond_pickaxe" -> new ItemStack(Items.DIAMOND_PICKAXE);
            case "minecraft:netherite_pickaxe" -> new ItemStack(Items.NETHERITE_PICKAXE);
            case "minecraft:wooden_hoe" -> new ItemStack(Items.WOODEN_HOE);
            case "minecraft:stone_hoe" -> new ItemStack(Items.STONE_HOE);
            case "minecraft:iron_hoe" -> new ItemStack(Items.IRON_HOE);
            case "minecraft:diamond_hoe" -> new ItemStack(Items.DIAMOND_HOE);
            case "minecraft:netherite_hoe" -> new ItemStack(Items.NETHERITE_HOE);
            case "minecraft:wooden_sword" -> new ItemStack(Items.WOODEN_SWORD);
            case "minecraft:stone_sword" -> new ItemStack(Items.STONE_SWORD);
            case "minecraft:iron_sword" -> new ItemStack(Items.IRON_SWORD);
            case "minecraft:diamond_sword" -> new ItemStack(Items.DIAMOND_SWORD);
            case "minecraft:netherite_sword" -> new ItemStack(Items.NETHERITE_SWORD);
            case "minecraft:wooden_axe" -> new ItemStack(Items.WOODEN_AXE);
            case "minecraft:stone_axe" -> new ItemStack(Items.STONE_AXE);
            case "minecraft:iron_axe" -> new ItemStack(Items.IRON_AXE);
            case "minecraft:diamond_axe" -> new ItemStack(Items.DIAMOND_AXE);
            case "minecraft:netherite_axe" -> new ItemStack(Items.NETHERITE_AXE);
            default -> ItemStack.EMPTY;
        };
    }

    /**
     * Called from the incoming-damage event before vanilla finishes the hit. Defer syncing
     * until the next entity tick so the actual attack's Unbreaking and weapon wear are applied
     * exactly once by Minecraft.
     */
    public static void onAttackHit(SmartPlayerEntity npc) {
        if (npc == null) return;
        npc.setPendingToolSync(true);
    }

    private static void syncPendingCombatTool(SmartPlayerEntity npc, ServerLevel level,
                                              NpcProfile profile, SmartPlayersSavedData data) {
        if (npc == null || level == null || profile == null || !npc.hasPendingToolSync()) return;
        ItemStack held = npc.getMainHandItem();
        if (held.isEmpty()) {
            profile.equippedTool = "";
            profile.equippedToolData = "";
            profile.equippedToolDamage = 0;
        } else {
            profile.equippedTool = BuiltInRegistries.ITEM.getKey(held.getItem()).toString();
            profile.equippedToolDamage = held.getDamageValue();
            profile.equippedToolData = NpcStoredStack.encodeSingle(held, level.registryAccess());
        }
        npc.setPendingToolSync(false);
        data.changed();
    }

    /** Restores saved equipment before a materialized NPC can be attacked. */
    public static void restoreEquipment(SmartPlayerEntity npc, NpcProfile profile) {
        if (npc == null || profile == null) return;
        equipTool(npc, profile);
        equipArmor(npc, profile);
        npc.setSmartPlayersEquipmentInitialized(true);
    }

    /** Syncs armor only after vanilla has applied damage and durability loss. */
    public static void onDamaged(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null) return;
        if (!npc.isSmartPlayersEquipmentInitialized()) {
            restoreEquipment(npc, profile);
            data.changed();
            return;
        }
        syncArmorSlot(npc, profile, EquipmentSlot.HEAD, "helmet");
        syncArmorSlot(npc, profile, EquipmentSlot.CHEST, "chestplate");
        syncArmorSlot(npc, profile, EquipmentSlot.LEGS, "leggings");
        syncArmorSlot(npc, profile, EquipmentSlot.FEET, "boots");
        data.changed();
    }

    private static void syncArmorSlot(SmartPlayerEntity npc, NpcProfile profile,
                                      EquipmentSlot slot, String profileSlot) {
        ItemStack stack = npc.getItemBySlot(slot);
        if (stack.isEmpty()) {
            NpcArmorCrafting.setItem(profile, profileSlot, "");
            NpcArmorCrafting.setDamage(profile, profileSlot, 0);
            NpcArmorCrafting.setData(profile, profileSlot, "");
            return;
        }
        String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        NpcArmorCrafting.setItem(profile, profileSlot, itemId);
        NpcArmorCrafting.setDamage(profile, profileSlot, stack.getDamageValue());
        NpcArmorCrafting.setData(profile, profileSlot, NpcStoredStack.encodeSingle(stack,
                ((ServerLevel) npc.level()).registryAccess()));
    }

    private static void equipArmor(SmartPlayerEntity npc, NpcProfile profile) {
        equipArmorSlot(npc, profile, EquipmentSlot.HEAD, "helmet");
        equipArmorSlot(npc, profile, EquipmentSlot.CHEST, "chestplate");
        equipArmorSlot(npc, profile, EquipmentSlot.LEGS, "leggings");
        equipArmorSlot(npc, profile, EquipmentSlot.FEET, "boots");
    }

    private static void equipArmorSlot(SmartPlayerEntity npc, NpcProfile profile,
                                       EquipmentSlot slot, String profileSlot) {
        ItemStack current = npc.getItemBySlot(slot);
        String itemId = NpcArmorCrafting.item(profile, profileSlot);
        if (itemId == null || itemId.isBlank()) {
            if (!current.isEmpty()) npc.setItemSlot(slot, ItemStack.EMPTY);
            return;
        }
        ItemStack desired = NpcArmorCrafting.equippedStack(profile, profileSlot,
                ((ServerLevel) npc.level()).registryAccess());
        if (desired.isEmpty()) return;
        if (!ItemStack.matches(current, desired)) {
            npc.setItemSlot(slot, desired);
        }
    }

    private static void damageTool(SmartPlayerEntity npc, NpcProfile profile) {
        if (profile.equippedTool == null || profile.equippedTool.isBlank()) return;
        boolean broke = NpcToolCrafting.damageTool(profile, (ServerLevel) npc.level());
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

    private static int toolEnchantmentLevel(ServerLevel level, NpcProfile profile,
                                             net.minecraft.resources.ResourceKey<Enchantment> key) {
        if (level == null || profile == null || key == null
                || profile.equippedTool == null || profile.equippedTool.isBlank()) return 0;
        ItemStack stack = new NpcStoredStack(profile.equippedTool, 1,
                profile.equippedToolData, profile.equippedToolDamage)
                .toItemStack(level.registryAccess());
        if (stack.isEmpty()) return 0;
        try {
            Holder<Enchantment> enchantment = level.registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
            return EnchantmentHelper.getEnchantmentsForCrafting(stack).getLevel(enchantment);
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static boolean isTargetResource(ServerLevel level, BlockPos position, BlockState state,
                                             NpcProfile profile, SmartPlayersSavedData data) {
        if (level == null || position == null || state == null || profile == null || data == null
                || data.isPlayerPlacedBlock(level.dimension().identifier().toString(), position)) return false;
        if (profile.equippedTool != null && profile.equippedTool.endsWith("_pickaxe")) {
            String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            if ("miner".equals(profile.profession)
                    && (path.endsWith("_ore") || "ancient_debris".equals(path)
                        || "glowstone".equals(path))
                    && (!"ancient_debris".equals(path)
                        || NpcToolCrafting.tierOf(profile.equippedTool) >= 4)) return true;
            if (isAncientDebrisTunnelBlock(level, position, state, profile)) return true;
            if (NpcNetherExpedition.needsObsidian(profile) && state.is(Blocks.OBSIDIAN)) return true;
            if (NpcNetherExpedition.needsFlint(profile) && state.is(Blocks.GRAVEL)) return true;
            return NpcSettlementBuilder.needsConstructionStone(profile) && state.is(Blocks.STONE);
        }
        return state.is(BlockTags.LOGS);
    }

    private static boolean isAncientDebrisTunnelBlock(ServerLevel level, BlockPos position,
                                                       BlockState state, NpcProfile profile) {
        if (!NpcDimensionPolicy.isNether(level.dimension().identifier().toString())
                || !"miner".equals(profile.profession)
                || NpcToolCrafting.tierOf(profile.equippedTool) < 4
                || !state.is(Blocks.NETHERRACK) || position.getY() < 8 || position.getY() > 32
                || profile.structureSites == null) return false;
        String[] parts = profile.structureSites.getOrDefault("nether_ancient_debris_target", "")
                .split("\\|");
        if (parts.length != 3) return false;
        try {
            BlockPos debris = new BlockPos(Integer.parseInt(parts[0]),
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            return NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER,
                    debris.getX(), debris.getZ())
                    && level.hasChunkAt(debris)
                    && level.getBlockState(debris).is(Blocks.ANCIENT_DEBRIS)
                    && Math.abs(position.getX() - debris.getX())
                        + Math.abs(position.getY() - debris.getY())
                        + Math.abs(position.getZ() - debris.getZ()) == 1;
        } catch (NumberFormatException ignored) {
            return false;
        }
    }

    private static BlockPos findNearestOre(ServerLevel level, SmartPlayerEntity npc, BlockPos origin,
                                             NpcProfile profile, SmartPlayersSavedData data) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        int heldToolTier = npc.getMainHandItem().isEmpty() ? 0
                : NpcToolCrafting.tierOf(BuiltInRegistries.ITEM.getKey(
                        npc.getMainHandItem().getItem()).toString());
        boolean inNether = NpcDimensionPolicy.isNether(
                level.dimension().identifier().toString());
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;

                // Ordinary Nether ores are searched around the current cave level.
                for (int dy = -8; dy <= 3; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate) || !isOre(level.getBlockState(candidate))) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(
                            level.getBlockState(candidate).getBlock()).getPath();
                    if ("ancient_debris".equals(path) || npc.isRejectedTargetLog(candidate, level.getGameTime())) continue;
                    double distance = candidate.distToCenterSqr(origin.getX() + 0.5D,
                            origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }

                // Ancient debris concentrates in low Nether Y levels, far below the roof
                // heightmap. Search that band separately with a smaller horizontal budget.
                if (inNether && heldToolTier >= 4
                        && Math.abs(dx) <= SEARCH_RADIUS / 2 && Math.abs(dz) <= SEARCH_RADIUS / 2) {
                    int debrisMinY = Math.max(level.getMinY() + 8, 8);
                    int debrisMaxY = Math.min(level.getMaxY() - 2, 32);
                    for (int y = debrisMinY; y <= debrisMaxY; y++) {
                        BlockPos debris = new BlockPos(x, y, z);
                        if (!level.hasChunkAt(debris)
                                || !level.getBlockState(debris).is(Blocks.ANCIENT_DEBRIS)
                                || data.isPlayerPlacedBlock(level.dimension().identifier().toString(), debris)
                                || npc.isRejectedTargetLog(debris, level.getGameTime())) continue;

                        BlockPos miningTarget = debris;
                        if (findReachableApproach(level, npc, debris) == null) {
                            miningTarget = nearestReachableNetherrack(level, npc, debris, data);
                            if (miningTarget == null) continue;
                        } else {
                            clearAncientDebrisTunnelTarget(profile);
                        }

                        double distance = miningTarget.distToCenterSqr(
                                origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                        // Prioritize an actual exposed seam; otherwise open the single natural
                        // netherrack block covering the vein and re-evaluate next work cycle.
                        double score = distance + Math.abs(origin.getY() - miningTarget.getY()) * 2.5D
                                + (miningTarget.equals(debris) ? 0.0D : 16.0D);
                        if (score < bestDistance) {
                            best = miningTarget;
                            bestDistance = score;
                            if (!miningTarget.equals(debris)) {
                                if (profile.structureSites == null) {
                                profile.structureSites = new java.util.LinkedHashMap<>();
                            }
                            profile.structureSites.put("nether_ancient_debris_target",
                                    debris.getX() + "|" + debris.getY() + "|" + debris.getZ());
                            }
                        }
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos nearestReachableNetherrack(ServerLevel level, SmartPlayerEntity npc,
                                                              BlockPos debris, SmartPlayersSavedData data) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        String dimension = level.dimension().identifier().toString();
        for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.values()) {
            BlockPos cover = debris.relative(direction);
            if (!level.hasChunkAt(cover) || !level.getBlockState(cover).is(Blocks.NETHERRACK)
                    || data.isPlayerPlacedBlock(dimension, cover)) continue;
            BlockPos approach = findReachableApproach(level, npc, cover);
            if (approach == null) continue;
            double distance = approach.distToCenterSqr(npc.getX(), npc.getY(), npc.getZ());
            if (distance < bestDistance) {
                best = cover;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static void clearAncientDebrisTunnelTarget(NpcProfile profile) {
        if (profile != null && profile.structureSites != null) {
            profile.structureSites.remove("nether_ancient_debris_target");
        }
    }

    private static boolean hasExposedMiningFace(ServerLevel level, BlockPos ore) {
        for (net.minecraft.core.Direction direction : net.minecraft.core.Direction.values()) {
            BlockPos adjacent = ore.relative(direction);
            if (!level.hasChunkAt(adjacent)) continue;
            if (level.getBlockState(adjacent).isAir()
                    && level.getFluidState(adjacent).isEmpty()) return true;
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

    private static boolean isOre(BlockState state) {
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return path.endsWith("_ore") || path.equals("ancient_debris") || path.equals("glowstone");
    }

    private static void craftFood(NpcProfile profile) {
        if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
    }

    private static BlockPos findNearestFoodSource(ServerLevel level, SmartPlayerEntity npc, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (npc.isRejectedTargetLog(candidate, level.getGameTime())) continue;
                    BlockState state = level.getBlockState(candidate);
                    boolean matureBerry = state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2;
                    boolean matureCrop = state.getBlock() instanceof CropBlock crop
                            && state.getValue(CropBlock.AGE) >= crop.getMaxAge();
                    if (!matureBerry && !matureCrop) continue;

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

    private static void gatherFoodSource(ServerLevel level, BlockPos position, NpcProfile profile,
                                         SmartPlayersSavedData data) {
        BlockState state = level.getBlockState(position);
        if (state.is(Blocks.SWEET_BERRY_BUSH)) {
            int age = state.getValue(SweetBerryBushBlock.AGE);
            if (age < 2) return;
            int amount = age == 3 ? 2 : 1;
            level.setBlock(position, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
            NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, level.getGameTime());
            NpcLootCollection.collectOrDrop(level, position, profile, "minecraft:sweet_berries", amount);
            profile.lastAction = "foraged sweet berries";
            data.changed();
            return;
        }

        if (!(state.getBlock() instanceof CropBlock crop)
                || state.getValue(CropBlock.AGE) < crop.getMaxAge()) return;

        String cropId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, level.getGameTime());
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
                return;
            }
        }
        level.setBlock(position, Blocks.AIR.defaultBlockState(), 3);
        craftFood(profile);
        NpcFarming.plantAt(level, position, profile);
        profile.lastAction = "harvested " + cropId;
        data.changed();
    }

    private static BlockPos findNearestLog(ServerLevel level, SmartPlayerEntity npc, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;

                for (int dy = -3; dy <= 8; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate) || !level.getBlockState(candidate).is(BlockTags.LOGS)) continue;
                    // Work from the lowest connected trunk block instead of chasing leaves or the crown.
                    BlockPos trunk = candidate;
                    for (int depth = 0; depth < 16; depth++) {
                        BlockPos below = trunk.below();
                        if (!level.hasChunkAt(below) || !level.getBlockState(below).is(BlockTags.LOGS)) break;
                        trunk = below;
                    }
                    if (npc.isRejectedTargetLog(trunk, level.getGameTime())) continue;
                    double distance = trunk.distToCenterSqr(origin.getX() + 0.5D,
                            origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = trunk;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isAdjacentApproach(BlockPos approach, BlockPos target) {
        return approach != null && target != null && approach.getY() == target.getY()
                && Math.abs(approach.getX() - target.getX())
                + Math.abs(approach.getZ() - target.getZ()) == 1;
    }

    private static void moveToPositionIfNeeded(SmartPlayerEntity npc, BlockPos target, double speed) {
        Path current = npc.getNavigation().getPath();
        if (npc.getNavigation().isDone() || current == null || !target.equals(current.getTarget())) {
            npc.getNavigation().moveTo(target.getX() + 0.5D, target.getY(),
                    target.getZ() + 0.5D, speed);
        }
    }

    private static void moveToEntityIfNeeded(SmartPlayerEntity npc, ItemEntity target, double speed) {
        Path current = npc.getNavigation().getPath();
        if (npc.getNavigation().isDone() || current == null
                || !target.blockPosition().equals(current.getTarget())) {
            npc.getNavigation().moveTo(target, speed);
        }
    }

    private static BlockPos findReachableApproach(ServerLevel level, SmartPlayerEntity npc, BlockPos target) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        BlockPos[] approaches = {target.north(), target.south(), target.east(), target.west()};
        for (BlockPos approach : approaches) {
            if (!level.hasChunkAt(approach) || !level.getBlockState(approach).isAir()
                    || !level.getBlockState(approach.above()).isAir()) continue;
            Path path = npc.getNavigation().createPath(approach, 0);
            if (path == null || !path.canReach()) continue;
            double distance = approach.distToCenterSqr(npc.getX(), npc.getY(), npc.getZ());
            if (distance < bestDistance) {
                best = approach;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static void wanderNearby(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        long now = level.getGameTime();
        if (!npc.getNavigation().isDone() || now < npc.getNextAmbientAction()) return;
        RandomSource random = RandomSource.create(level.getSeed() ^ now ^ npc.getUUID().getLeastSignificantBits());
        BlockPos origin = npc.blockPosition();
        for (int attempt = 0; attempt < 8; attempt++) {
            int x = origin.getX() + random.nextInt(17) - 8;
            int z = origin.getZ() + random.nextInt(17) - 8;
            if (!NpcDimensionPolicy.withinTravelBounds(
                    level.dimension().identifier().toString(), x, z)) continue;
            // Do not query heightmaps in unloaded chunks and accidentally load/generate terrain.
            if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos destination = new BlockPos(x, y, z);
            // MOTION_BLOCKING_NO_LEAVES places the destination above solid terrain;
            // verify the feet and head positions are clear without deprecated block helpers.
            if (!level.hasChunkAt(destination) || !level.getBlockState(destination).isAir()
                    || !level.getBlockState(destination.above()).isAir()) continue;
            Path path = npc.getNavigation().createPath(destination, 0);
            if (path == null || !path.canReach()) continue;
            npc.getNavigation().moveTo(destination.getX() + 0.5D, destination.getY(),
                    destination.getZ() + 0.5D, 1.0D);
            npc.setNextAmbientAction(now + 35L + random.nextInt(45));
            profile.lastAction = "exploring nearby";
            return;
        }
        npc.setNextAmbientAction(now + 40L);
    }

    private static boolean handleGroundPickup(ServerLevel level, SmartPlayerEntity npc,
                                               NpcProfile profile, SmartPlayersSavedData data) {
        long now = level.getGameTime();
        ItemEntity target = npc.getPickupTarget();
        if (target != null && (!target.isAlive() || target.getItem().isEmpty()
                || target.distanceToSqr(npc) > 144.0D)) {
            npc.setPickupTarget(null);
            target = null;
        }

        if (target == null && now >= npc.getNextItemPickupSearch()) {
            npc.setNextItemPickupSearch(now + 20L);
            ItemEntity best = null;
            double bestScore = -Double.MAX_VALUE;
            for (ItemEntity candidate : level.getEntitiesOfClass(ItemEntity.class,
                    npc.getBoundingBox().inflate(9.0D),
                    entity -> entity.isAlive() && !entity.getItem().isEmpty()
                            && !NpcNetherExpedition.isBarterItem(profile, entity))) {
                ItemStack stack = candidate.getItem();
                String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                int score = NpcItemPickupPolicy.score(itemId, profile.profession,
                        profile.hunger, profile.countItem(itemId));
                boolean emergencyFood = profile.hunger <= 65 && NpcProfile.isFood(itemId);
                if (score < 24 || (!emergencyFood && !profile.canAddStack(candidate.getItem()))) continue;
                double itemDistance = npc.distanceToSqr(candidate);
                if (itemDistance > 2.25D) {
                    Path path = npc.getNavigation().createPath(candidate, 0);
                    if (path == null || !path.canReach()) continue;
                }
                // Items already within pickup reach do not need an A* route.
                double rank = score * 0.1D - itemDistance;
                if (rank > bestScore) {
                    best = candidate;
                    bestScore = rank;
                }
            }
            npc.setPickupTarget(best);
            target = best;
        }

        if (target == null) return false;
        if (target.distanceToSqr(npc) > 2.25D) {
            moveToEntityIfNeeded(npc, target, 1.05D);
            if (npc.isNavigationStuck(target.blockPosition(), now)) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                npc.setPickupTarget(null);
                npc.setNextItemPickupSearch(now + 40L);
                return false;
            }
            profile.lastAction = "collecting dropped items";
            return true;
        }

        npc.resetNavigationProgress();
        ItemStack dropped = target.getItem();
        String itemId = BuiltInRegistries.ITEM.getKey(dropped.getItem()).toString();
        if (!profile.canAddStack(dropped) && NpcSurvivalNeeds.eatFoodItem(profile, itemId)) {
            npc.heal(NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));
            dropped.shrink(1);
            if (dropped.isEmpty()) target.discard();
            else target.setItem(dropped);
            npc.setPickupTarget(null);
            npc.setNextItemPickupSearch(now + 10L);
            profile.lastAction = "ate " + itemId + " from the ground";
            data.changed();
            return true;
        }
        int requested = Math.min(dropped.getCount(),
                profile.inventoryRoomForItem(itemId));
        if (!dropped.isComponentsPatchEmpty() || dropped.isDamageableItem()) {
            String encoded = NpcStoredStack.encodeSingle(dropped);
            long richRoom = Math.max(0, NpcProfile.INVENTORY_SLOTS - profile.usedInventorySlots())
                    * (long) Math.max(1, dropped.getMaxStackSize());
            if (!encoded.isBlank() && profile.richInventory != null) {
                for (NpcStoredStack stored : profile.richInventory) {
                    if (stored != null && itemId.equals(stored.itemId) && encoded.equals(stored.stackData)) {
                        richRoom += Math.max(0, Math.min(dropped.getMaxStackSize(), stored.maxStackSize)
                                - stored.count);
                    }
                }
            }
            requested = (int) Math.min(dropped.getCount(), richRoom);
        }
        ItemStack collectedStack = dropped.copy();
        collectedStack.setCount(requested);
        int collected = profile.addStack(collectedStack);
        if (collected <= 0) {
            npc.setPickupTarget(null);
            return false;
        }

        ItemStack remainder = dropped.copy();
        remainder.shrink(collected);
        if (remainder.isEmpty()) target.discard();
        else target.setItem(remainder);
        npc.setPickupTarget(null);
        npc.setNextItemPickupSearch(now + 10L);
        profile.lastAction = "picked up " + collected + " " + itemId;
        data.changed();
        return true;
    }

}
