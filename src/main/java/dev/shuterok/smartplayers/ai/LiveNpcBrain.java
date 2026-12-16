package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.market.NpcSettlementStorage;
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
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.InteractionHand;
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
    private static final int TREE_SEARCH_VERTICAL_RADIUS = 48;
    private static final int TREE_MAX_TRUNK_HEIGHT = 32;
    private static final int TREE_MAX_STUMP_GAP = 32;
    private static final int ORE_SEARCH_VERTICAL_RADIUS = 64;
    private static final long HUNGER_INTERVAL = 1200L;
    private static final String HEALING_FOOD_NEXT_TICK = "healing_food_next_tick";
    private static final long FOOD_EAT_COOLDOWN_TICKS = 32L;
    private static final String NETHER_DEBRIS_TARGET_KEY = "nether_ancient_debris_target";
    private static final String COMBAT_TARGET_REVIEW_NEXT_TICK = "combat_target_review_next_tick";
    private static final long COMBAT_TARGET_REVIEW_INTERVAL = 20L;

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
        NpcTreeHarvestSession.ensureDimension(level, profile);
        profile.biomeId = level.getBiome(npc.blockPosition()).unwrapKey()
                .map(key -> key.identifier().toString()).orElse(profile.biomeId);
        profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));

        NpcLootCollection.materializePendingDrops(level, npc.blockPosition(), profile, data);
        if (!npc.isSmartPlayersEquipmentInitialized()) restoreEquipment(npc, profile);
        long now = level.getGameTime();
        // The SmartBrainLib core reflex runs every server tick; do not overwrite its
        // projectile-dodge path with the ten-tick strategic/task planner.
        if (NpcCombatTactics.isProjectileEvasionActive(profile, now)) return;
        NpcStrategicPlanner.refresh(profile, now);
        LivingEntity currentTarget = npc.getTarget();
        boolean targetAlreadyEngaged = currentTarget != null && currentTarget.isAlive()
                && !currentTarget.isRemoved() && currentTarget.level() == level;
        // Do not run crafting jobs while an active target owns the NPC. Combat loadout
        // changes are allowed, but ordinary food/tool/armor crafting waits until after
        // the fight so inventories and reserved project materials remain stable.
        if (!targetAlreadyEngaged) craftFood(profile);
        if (isCombatOpponent(currentTarget)) {
            NpcToolCrafting.prepareCombatWeapon(profile);
        } else if (!targetAlreadyEngaged) {
            craftTools(profile);
        }
        equipTool(npc, profile);
        if (!targetAlreadyEngaged) NpcArmorCrafting.craftBestArmor(profile);
        NpcStrategicPlanner.refresh(profile, now);
        equipArmor(npc, profile);
        npc.setSmartPlayersEquipmentInitialized(true);
        boolean atHomeDimension = NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                level.dimension().identifier().toString());
        // Hunger is a survival reflex and is intentionally maintained even during combat.
        maintainHunger(level, npc, profile);
        if (NpcNetherExpedition.protectsPiglins(profile) && currentTarget instanceof Piglin) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            currentTarget = null;
        }
        // Manual hunting and revenge targets are not always owned by a TargetGoal.
        // Explicitly release removed/dead entities or they can keep the live brain in
        // its combat branch forever after the victim has already died.
        if (currentTarget != null && (!currentTarget.isAlive() || currentTarget.isRemoved()
                || currentTarget.level() != level)) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            NpcCombatShield.stopBlocking(npc);
            NpcCombatShield.clearCombatSchedule(profile);
            NpcCombatTactics.clearRangedPosition(profile);
            NpcCombatTactics.clearEmergencyRetreat(profile);
            NpcCombatTaskWatchdog.reset(profile);
            profile.lastAction = "released a defeated or unloaded target";
            data.changed();
            currentTarget = null;
        }
        // A neutral player is only a valid opponent after a direct attack or an
        // established hostile relation. HurtByTargetGoal alone must not start PvP.
        if (currentTarget instanceof ServerPlayer player
                && !NpcClanEngine.isHostileToPlayer(data, profile, player.getUUID())
                && npc.getLastHurtByMob() != player) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            NpcCombatTaskWatchdog.reset(profile);
            profile.lastAction = "ignored a player with no hostile relationship";
            data.changed();
            currentTarget = null;
        }
        if (currentTarget != null && NpcCombatTaskWatchdog.isRejected(
                profile, currentTarget.getUUID().toString(), now)) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            currentTarget = null;
        }
        if (currentTarget != null && isCombatOpponent(currentTarget)
                && reviewCombatTarget(level, npc, profile, data, currentTarget, now)) {
            currentTarget = npc.getTarget();
        }
        if (currentTarget == null) acquireHostileTarget(level, npc, profile, data);
        currentTarget = npc.getTarget();
        if (currentTarget instanceof Mob hostile && currentTarget instanceof Enemy
                && !NpcCombatEngagement.engageUnclaimedEnemy(npc, hostile)) {
            npc.setTarget(null);
            npc.getNavigation().stop();
            NpcCombatTaskWatchdog.reset(profile);
            profile.lastAction = "left a hostile mob already engaged by another entity";
            data.changed();
            currentTarget = null;
        }
        if (currentTarget != null) {
            if (isCombatOpponent(currentTarget)) {
                NpcToolCrafting.prepareCombatWeapon(profile);
                equipTool(npc, profile);
            }
            NpcTaskPlanner.activate(profile, "combat", now);
            boolean combatProgress = NpcCombatTaskWatchdog.observe(profile,
                    currentTarget.getUUID().toString(), currentTarget.getHealth(),
                    npc.distanceToSqr(currentTarget), now);
            if (NpcCombatTaskWatchdog.timedOut(profile, now, 1_200L)) {
                String abandonedName = currentTarget.getName().getString();
                NpcCombatTaskWatchdog.reject(profile, currentTarget.getUUID().toString(), now + 1_200L);
                npc.setTarget(null);
                npc.getNavigation().stop();
                NpcCombatShield.stopBlocking(npc);
                NpcCombatShield.clearCombatSchedule(profile);
                NpcCombatTactics.clearRangedPosition(profile);
                NpcCombatTactics.clearEmergencyRetreat(profile);
                NpcCombatEnvironmentTactics.clear(profile);
                NpcTaskPlanner.fail(profile, now);
                profile.lastAction = "abandoned unreachable combat target " + abandonedName;
                data.changed();
                // Do not continue to aim/block/attack the stale local target variable.
                // The normal planner resumes on the next staggered brain tick.
                return;
            } else if (combatProgress) {
                NpcTaskPlanner.renew(profile, now, 1_200L);
            }
            if (NpcCombatShield.maintain(npc, profile, currentTarget, now)) data.changed();
            boolean retreating = npc.getTarget() == currentTarget
                    && NpcCombatTactics.maintainEmergencyRetreat(
                            level, npc, profile, currentTarget, now);
            if (retreating) {
                NpcTaskPlanner.renew(profile, now, 1_200L);
                data.changed();
                return;
            }
            boolean fired = npc.getTarget() == currentTarget
                    && NpcRangedCombat.tryFire(level, npc, profile, currentTarget, now);
            boolean environmentRepositioning = NpcCombatEnvironmentTactics.maintainPosition(
                    level, npc, profile, currentTarget, now);
            boolean rangedRepositioning = !environmentRepositioning && currentTarget instanceof Enemy
                    && NpcCombatTactics.maintainRangedSpacing(level, npc, profile, currentTarget, now);
            if (environmentRepositioning || rangedRepositioning) {
                data.changed();
            } else if (fired) {
                npc.getNavigation().stop();
                data.changed();
            }
            if (!(currentTarget instanceof Enemy)) NpcCombatTactics.clearRangedPosition(profile);
            return;
        }
        NpcCombatShield.stopBlocking(npc);
        if (NpcCombatShield.clearCombatSchedule(profile)) data.changed();
        NpcCombatEnvironmentTactics.clear(profile);
        NpcCombatTactics.clearRangedPosition(profile);
        NpcCombatTactics.clearEmergencyRetreat(profile);
        NpcCombatTaskWatchdog.reset(profile);

        if (obeyPlayerCommand(level, npc, profile)) {
            // Explicit player orders take ownership before background jobs. A stay/follow/
            // guard command must not be preceded by farming, portal preparation or barter.
            NpcTreeHarvestSession.clear(profile);
            npc.setTargetLog(null);
            NpcTaskPlanner.activate(profile, "command", now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return;
        }

        if (NpcPathfindingEngine.mayCollectItemsNow(profile)
                && handleGroundPickup(level, npc, profile, data)) {
            NpcTaskPlanner.activate(profile, "pickup", now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return;
        }

        int foodReserve = "farmer".equals(profile.profession) ? 4 : 2;
        int foodThreshold = "farmer".equals(profile.profession) ? 80 : 65;
        boolean needsFood = profile.hunger < foodThreshold && profile.totalFood() < foodReserve;
        // Loaded NPCs bypass the virtual simulation while players are nearby. Give the
        // live brain the missing first-home objective so they do not gather forever.
        boolean needsStarterHome = atHomeDimension && !profile.homeBuilt && !profile.virtualHomePending
                && now >= profile.nextHomeBuildAttempt
                && NpcHouseBuilder.nextAffordableTier(profile) == 1;
        boolean needsPortalMaterials = NpcNetherExpedition.needsPortalMaterialWork(level, profile, now);
        boolean needsFurnishing = atHomeDimension && NpcHomeFurnishing.canProgress(profile);
        BlockPos farmWork = atHomeDimension ? NpcFarming.workPosition(profile) : null;
        boolean needsFarmWork = farmWork != null && level.hasChunkAt(farmWork)
                && NpcFarming.workDue(level, profile);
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
        BlockPos furnaceWork = NpcFurnaceProcessing.workPosition(level, profile);
        boolean needsSmelting = atHomeDimension && profile.homeFurnished
                && furnaceWork != null && level.hasChunkAt(furnaceWork)
                && NpcFurnaceProcessing.canProgress(level, profile);
        BlockPos craftingWork = NpcRecipeCrafting.workPosition(profile);
        boolean needsCrafting = atHomeDimension && craftingWork != null
                && level.hasChunkAt(craftingWork) && NpcRecipeCrafting.canProgress(level, profile);
        BlockPos stableWork = NpcStableManager.workPosition(profile);
        boolean needsStable = atHomeDimension && stableWork != null
                && level.hasChunkAt(stableWork) && NpcStableManager.canWork(level, profile);
        boolean needsStorageWork = atHomeDimension
                && NpcSettlementStorage.hasWork(level, data, profile);
        boolean storedFoodAvailable = needsFood
                && NpcSettlementStorage.hasFoodAvailable(level, data, profile);
        boolean inventoryHasRoom = profile.hasInventorySpace();
        String selectedTask = NpcTaskPlanner.select(profile, now,
                new NpcTaskPlanner.Candidate("food", needsFood
                        ? (profile.hunger <= 20 || (profile.hunger <= 35 && profile.totalFood() == 0) ? 160 : 92)
                        : -1),
                new NpcTaskPlanner.Candidate("nether_expedition",
                        NpcNetherExpedition.needsExecution(level, profile) ? 138 : -1),
                new NpcTaskPlanner.Candidate("portal_materials", needsPortalMaterials ? 48 : -1),
                new NpcTaskPlanner.Candidate("construction",
                        atHomeDimension && (NpcHouseBuilder.isConstructing(profile)
                                || NpcSettlementBuilder.isConstructing(profile)) ? 100 : -1),
                new NpcTaskPlanner.Candidate("starter_home", needsStarterHome ? 94 : -1),
                new NpcTaskPlanner.Candidate("home_furnishing", needsFurnishing ? 74 : -1),
                new NpcTaskPlanner.Candidate("farm_work", needsFarmWork ? 68 : -1),
                new NpcTaskPlanner.Candidate("house_upgrade", needsHouseUpgrade ? 56 : -1),
                new NpcTaskPlanner.Candidate("smelting", needsSmelting ? 72 : -1),
                new NpcTaskPlanner.Candidate("strategic_progression",
                        NpcStrategicPlanner.liveTaskPriority(level, profile)),
                new NpcTaskPlanner.Candidate("crafting", needsCrafting ? 70 : -1),
                new NpcTaskPlanner.Candidate("equipment_work", needsEquipmentWork ? 58 : -1),
                new NpcTaskPlanner.Candidate("enchanting", needsEnchanting ? 52 : -1),
                new NpcTaskPlanner.Candidate("facility_build", needsFacility ? 44 : -1),
                new NpcTaskPlanner.Candidate("stable", needsStable ? 38 : -1),
                new NpcTaskPlanner.Candidate("settlement_storage", needsStorageWork
                        ? (storedFoodAvailable ? 170 : 62) : -1),
                new NpcTaskPlanner.Candidate("resource_gather", inventoryHasRoom ? 34 : -1),
                new NpcTaskPlanner.Candidate("explore", 1));

        if ("nether_expedition".equals(selectedTask)
                && NpcNetherExpedition.needsExecution(level, profile)) {
            NpcNetherExpedition.tickLive(level, npc, profile, now);
            data.changed();
            NpcTaskPlanner.renew(profile, now, 1_200L);
            return;
        }

        if ("portal_materials".equals(selectedTask) && needsPortalMaterials) {
            if (NpcNetherExpedition.preparePortalMaterials(level, npc, profile)) {
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                // A failed local attempt backs off; normal gathering can then find
                // obsidian/flint or a safer region instead of spinning on portal prep.
                NpcTaskPlanner.fail(profile, now);
            }
            return;
        }

        if ("settlement_storage".equals(selectedTask) && needsStorageWork) {
            int materialized = NpcSettlementStorage.materializeVirtualStock(level, data, profile);
            int withdrawn = NpcSettlementStorage.withdrawNeeded(level, data, profile);
            int deposited = NpcSettlementStorage.depositSurplus(level, data, profile);
            if (materialized + withdrawn + deposited > 0) {
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
        }

        if ("construction".equals(selectedTask) && atHomeDimension
                && (NpcHouseBuilder.isConstructing(profile) || NpcSettlementBuilder.isConstructing(profile))) {
            handleConstructionWork(level, npc, profile, data);
            return;
        }

        if ("starter_home".equals(selectedTask) && needsStarterHome) {
            boolean started = NpcHouseBuilder.buildNextLive(level, npc.blockPosition(), profile);
            if (started && NpcHouseBuilder.isConstructing(profile)) {
                NpcTaskPlanner.renew(profile, now, 1_200L);
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            data.changed();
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

        if ("farm_work".equals(selectedTask) && needsFarmWork) {
            double distance = npc.distanceToSqr(
                    farmWork.getX() + 0.5D, farmWork.getY(), farmWork.getZ() + 0.5D);
            if (distance > 4.0D) {
                moveToPositionIfNeeded(npc, farmWork, 1.0D);
                if (npc.isNavigationStuck(farmWork, now)) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                    NpcTaskPlanner.fail(profile, now);
                    profile.lastAction = "could not reach the farmstead work point";
                } else {
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                }
                return;
            }

            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            boolean worked = NpcFarming.workFarm(level, profile);
            if (!worked) worked = NpcFarming.plantNearby(level, NpcFarming.farmCenter(profile), profile);
            if (!worked) worked = NpcFarming.gatherSeedsFromGrass(
                    level, NpcFarming.farmCenter(profile), profile);
            if (!worked) worked = NpcFarming.createFarmPlot(level, profile);
            if (worked) {
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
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

        if ("stable".equals(selectedTask) && needsStable) {
            double distance = npc.distanceToSqr(
                    stableWork.getX() + 0.5D, stableWork.getY(), stableWork.getZ() + 0.5D);
            if (distance > 4.0D) {
                moveToPositionIfNeeded(npc, stableWork, 1.0D);
                if (npc.isNavigationStuck(stableWork, now)) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                    NpcTaskPlanner.fail(profile, now);
                    profile.lastAction = "could not reach the animal stable";
                } else {
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                }
                return;
            }
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (NpcStableManager.workAtStable(level, profile)) {
                NpcTaskPlanner.complete(profile);
                data.changed();
            } else {
                NpcTaskPlanner.fail(profile, now);
            }
            return;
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
            NpcTreeHarvestSession.clear(profile);
            npc.setTargetLog(null);
            wanderNearby(level, npc, profile);
            return;
        }

        // Professions are preferences, not job locks. A captured tree-log component,
        // however, remains one work order until all of its connected logs are removed.
        BlockPos target = npc.getTargetLog();
        if (profile.treeHarvestActive) {
            BlockPos queued = NpcTreeHarvestSession.peek(level, profile);
            if (queued == null) {
                if (NpcTreeHarvestSession.remaining(profile) == 0) {
                    NpcTreeHarvestSession.clear(profile);
                    NpcTaskPlanner.complete(profile);
                    target = null;
                } else {
                    // The next remaining log is in an unloaded chunk. Do not generate it;
                    // retain the saved work order and resume when it is naturally loaded.
                    npc.setTargetLog(null);
                    npc.setNextResourceSearch(now + 20L);
                    return;
                }
            } else if (target == null || !NpcTreeHarvestSession.isCurrent(profile, target)) {
                npc.setTargetLog(queued);
                target = queued;
            }
        }

        if (target != null && (!level.hasChunkAt(target)
                || !isTargetResource(level, npc, target, profile))) {
            if (profile.treeHarvestActive && NpcTreeHarvestSession.isCurrent(profile, target)) {
                BlockPos nextTreeLog = NpcTreeHarvestSession.advance(level, profile, target);
                npc.setTargetLog(nextTreeLog);
                target = nextTreeLog;
                if (target == null && profile.treeHarvestActive) {
                    npc.setNextResourceSearch(now + 20L);
                    return;
                }
                if (!profile.treeHarvestActive) NpcTaskPlanner.complete(profile);
            } else {
                npc.setTargetLog(null);
                // A phase change can make the old resource obsolete. Search for the
                // next dependency immediately rather than idling through the old cooldown.
                npc.setNextResourceSearch(level.getGameTime());
                target = null;
            }
        }

        if (target == null && level.getGameTime() >= npc.getNextResourceSearch()) {
            if ("strategic_progression".equals(selectedTask)) {
                if (NpcStrategicPlanner.needsWoodForPickaxe(profile)
                        || !NpcToolCrafting.hasPickaxeAtTier(profile, 1)) {
                    target = findNearestLog(level, npc, npc.blockPosition());
                } else if (NpcStrategicPlanner.needsCobblestone(profile)) {
                    target = findNearestStone(level, npc, npc.blockPosition());
                } else if (NpcStrategicPlanner.needsIronOre(level, profile)) {
                    target = NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                            ? findNearestOre(level, npc, npc.blockPosition(), profile)
                            : findNearestLog(level, npc, npc.blockPosition());
                } else if (NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)) {
                    target = NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                            ? findNearestOre(level, npc, npc.blockPosition(), profile)
                            : findNearestLog(level, npc, npc.blockPosition());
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
                        npc.setNextResourceSearch(level.getGameTime() + 200L);
                        data.changed();
                        return;
                    }
                    if (descent.blockToMine() != null) {
                        target = descent.blockToMine();
                    } else {
                        BlockPos landing = descent.feetPosition();
                        Path descentPath = npc.getNavigation().createPath(landing, 0);
                        if (descentPath != null && descentPath.canReach()) {
                            moveToPositionIfNeeded(npc, landing, 0.8D);
                            profile.lastAction = "descending a safe spiral staircase toward the located ancient debris";
                            NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                        } else {
                            npc.getNavigation().stop();
                            npc.resetNavigationProgress();
                            profile.lastAction = "waiting for a safe navigable Nether descent step";
                            NpcTaskPlanner.fail(profile, level.getGameTime());
                        }
                        npc.setNextResourceSearch(level.getGameTime() + 20L);
                        data.changed();
                        return;
                    }
                } else {
                    // The NPC has reached the target's layer (or is below it); now mine
                    // the real block through the ordinary reachable-ore path.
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
            if (target == null && !"strategic_progression".equals(selectedTask))
                target = NpcNetherExpedition.findPortalMaterialTarget(
                    level, npc.blockPosition(), profile, SEARCH_RADIUS);
            if (target == null && !"strategic_progression".equals(selectedTask)) target = "miner".equals(profile.profession)
                    && NpcToolCrafting.isPickaxe(profile.equippedTool)
                    ? findNearestOre(level, npc, npc.blockPosition(), profile) : null;
            if (target == null && !"strategic_progression".equals(selectedTask)
                    && NpcToolCrafting.isPickaxe(profile.equippedTool)
                    && NpcSettlementBuilder.needsConstructionStone(profile)) {
                target = findNearestStone(level, npc, npc.blockPosition());
            }
            if (target == null && !"strategic_progression".equals(selectedTask))
                target = findNearestLog(level, npc, npc.blockPosition());

            // Capture the complete connected natural-log component once. This keeps
            // the tree as one objective even if its first log satisfies an immediate
            // recipe and the strategic planner would otherwise switch tasks.
            if (target != null && !profile.treeHarvestActive
                    && level.getBlockState(target).is(BlockTags.LOGS)
                    && NpcTreeHarvestSession.begin(level, npc, profile, target)) {
                BlockPos firstTreeLog = NpcTreeHarvestSession.peek(level, profile);
                if (firstTreeLog != null) target = firstTreeLog;
            }
            npc.setNextResourceSearch(level.getGameTime() + 100L);
            npc.setTargetLog(target);
        }

        if (target == null) {
            if ("resource_gather".equals(selectedTask)
                    || "strategic_progression".equals(selectedTask)) {
                // A resource task with no reachable local target must not own the
                // NPC for its full watchdog timeout while it wanders in place.
                // Back off this specific objective so exploration or another useful
                // task can take over and discover a different resource region.
                NpcTaskPlanner.fail(profile, now);
                profile.lastAction = "no reachable local resource; releasing the mining task to scout elsewhere";
                npc.setTargetLog(null);
                npc.getNavigation().stop();
                data.changed();
                return;
            }
            wanderNearby(level, npc, profile);
            return;
        }

        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToBlock(
                level, npc, profile, target, 1.0D);
        if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
            npc.setLastNavigationFailure(profile.lastAction);
            npc.rejectTargetLog(target, now + 200L);
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            npc.setTargetLog(null);
            String routeFailure = profile.lastAction != null
                    && profile.lastAction.startsWith("navigation blocked:")
                    ? profile.lastAction : "navigation engine returned BLOCKED";
            if (profile.treeHarvestActive && NpcTreeHarvestSession.isCurrent(profile, target)) {
                // A blocked branch/log must not abandon the rest of the same tree.
                BlockPos nextTreeLog = NpcTreeHarvestSession.advance(level, profile, target);
                if (nextTreeLog != null) {
                    npc.setTargetLog(nextTreeLog);
                    profile.lastAction = "skipped an unreachable tree log and continued felling; "
                            + routeFailure;
                    npc.setNextResourceSearch(now + 1L);
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                } else if (profile.treeHarvestActive && NpcTreeHarvestSession.remaining(profile) > 0) {
                    // The remaining part of the tree is in an unloaded chunk.
                    profile.lastAction = "paused tree felling until its remaining logs are loaded";
                    npc.setNextResourceSearch(now + 20L);
                    NpcTaskPlanner.renew(profile, now, 1_200L);
                } else {
                    NpcTreeHarvestSession.clear(profile);
                    profile.lastAction = "finished the reachable part of a tree after skipping a blocked log";
                    NpcTaskPlanner.complete(profile);
                }
            } else {
                // Reject only this resource, not the entire gathering objective.
                npc.setNextResourceSearch(now + 1L);
                profile.lastAction = "resource is unreachable; searching for another; " + routeFailure;
                NpcTaskPlanner.renew(profile, now, 1_200L);
            }
            data.changed();
            return;
        }
        if (route != NpcPathfindingEngine.NavigationResult.ARRIVED) {
            NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
            return;
        }

        npc.resetNavigationProgress();
        npc.getNavigation().stop();
        npc.getLookControl().setLookAt(target.getX() + 0.5D,
                target.getY() + 0.5D, target.getZ() + 0.5D);
        // Make resource work visible rather than standing motionless through the work timer.
        npc.swingForAttack(InteractionHand.MAIN_HAND);
        if (npc.incrementChoppingTicks() < CHOP_TICKS) return;

        boolean descentBlock = isNetherDescentBlockTarget(level, npc, target, profile);
        BlockState state = level.getBlockState(target);
        String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        if (level.destroyBlock(target, false)) {
            NpcResourceLedger.recordPhysicalBlockHarvest(data, profile, blockId, level.getGameTime());
            RandomSource dropRandom = RandomSource.create(
                    level.getSeed() ^ level.getGameTime() ^ target.asLong());
            NpcLootCollection.collectOrDrop(level, target, profile,
                    NpcLootTable.dropsForBlock(blockId, dropRandom));
            NpcExperienceProgression.grantForBlock(profile, blockId, dropRandom);
            data.addNpcCoins(profile.uuid, NpcLootTable.coinReward(blockId));
            boolean continuingTree = false;
            if (profile.treeHarvestActive && NpcTreeHarvestSession.isCurrent(profile, target)) {
                BlockPos nextTreeLog = NpcTreeHarvestSession.advance(level, profile, target);
                if (nextTreeLog != null) {
                    npc.setTargetLog(nextTreeLog);
                    profile.lastAction = "felled " + blockId + "; continuing through the remaining tree logs";
                    NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                    continuingTree = true;
                } else if (profile.treeHarvestActive && NpcTreeHarvestSession.remaining(profile) > 0) {
                    // Keep the committed session across unloaded chunk boundaries.
                    profile.lastAction = "felled " + blockId + "; waiting for the remaining tree logs to load";
                    npc.setTargetLog(null);
                    npc.setNextResourceSearch(level.getGameTime() + 20L);
                    NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                    damageTool(npc, profile);
                    craftTools(profile);
                    equipTool(npc, profile);
                    data.changed();
                    return;
                } else {
                    NpcTreeHarvestSession.clear(profile);
                    profile.lastAction = "finished felling the whole reachable tree";
                    NpcTaskPlanner.complete(profile);
                }
            } else {
                NpcTaskPlanner.complete(profile);
                profile.lastAction = descentBlock
                        ? "cleared a real Nether block for the safe ancient-debris staircase"
                        : "gathered " + blockId;
            }
            if ("minecraft:ancient_debris".equals(blockId)) clearCachedAncientDebrisTarget(profile);
            damageTool(npc, profile);
            craftTools(profile);
            equipTool(npc, profile);
            if (descentBlock) npc.setNextResourceSearch(level.getGameTime() + 1L);
            if (!continuingTree) npc.setTargetLog(null);
            data.changed();
        } else {
            npc.rejectTargetLog(target, level.getGameTime() + 200L);
            if (profile.treeHarvestActive && NpcTreeHarvestSession.isCurrent(profile, target)) {
                BlockPos nextTreeLog = NpcTreeHarvestSession.advance(level, profile, target);
                npc.setTargetLog(nextTreeLog);
                if (nextTreeLog != null) {
                    profile.lastAction = "skipped a log that could not be broken and continued felling";
                    NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                } else if (profile.treeHarvestActive && NpcTreeHarvestSession.remaining(profile) > 0) {
                    profile.lastAction = "paused tree felling until the remaining logs are loaded";
                    NpcTaskPlanner.renew(profile, level.getGameTime(), 1_200L);
                    npc.setNextResourceSearch(level.getGameTime() + 20L);
                } else {
                    NpcTreeHarvestSession.clear(profile);
                    NpcTaskPlanner.complete(profile);
                    profile.lastAction = "finished the accessible tree logs after a failed block break";
                }
            } else {
                profile.lastAction = "could not harvest " + blockId + "; searching for another resource";
            }
        }
        // One log is only a completed unit inside a tree session, not a completed task.
        if (!profile.treeHarvestActive) {
            npc.setTargetLog(null);
            npc.setNextResourceSearch(level.getGameTime() + 1L);
        }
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
        if (NpcWatchtowerDefense.acquireThreat(level, npc, profile)) return true;

        // Self-defence and hostile factions outrank opportunistic hunting. The old
        // first-match loops could make an NPC attack a harmless nearby animal while
        // a real hostile was already closing in.
        LivingEntity selectedHostile = selectBestCombatTarget(level, npc, profile, data, null);
        if (selectedHostile != null) {
            npc.setTarget(selectedHostile);
            profile.lastAction = "engaging " + selectedHostile.getName().getString()
                    + " after evaluating nearby threats";
            return true;
        }

        if (NpcRecipeCrafting.needsLeather(profile)) {
            for (Animal animal : level.getEntitiesOfClass(Animal.class,
                    npc.getBoundingBox().inflate(18.0D),
                    candidate -> !candidate.isBaby()
                            && (BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType()).getPath().equals("cow")
                                || BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType()).getPath().equals("mooshroom"))
                            && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
                npc.setTarget(animal);
                profile.lastAction = "hunting a cow for leather needed by the enchanting hall";
                return true;
            }
        }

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
        return false;
    }

    private static boolean reviewCombatTarget(ServerLevel level, SmartPlayerEntity npc,
                                              NpcProfile profile, SmartPlayersSavedData data,
                                              LivingEntity currentTarget, long now) {
        if (level == null || npc == null || profile == null || data == null || currentTarget == null) return false;
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        long nextReview = profile.taskCooldowns.getOrDefault(COMBAT_TARGET_REVIEW_NEXT_TICK, 0L);
        if (now < nextReview) return false;
        profile.taskCooldowns.put(COMBAT_TARGET_REVIEW_NEXT_TICK, now + COMBAT_TARGET_REVIEW_INTERVAL);

        java.util.List<NpcCombatTargetScorer.Candidate<LivingEntity>> candidates =
                collectCombatCandidates(level, npc, profile, data, currentTarget);
        NpcCombatTargetScorer.Candidate<LivingEntity> best =
                NpcCombatTargetScorer.selectBest(profile, candidates);
        if (best == null) {
            // The current opponent may have become neutral, or may have joined somebody
            // else's fight. Do not keep chasing a target that is no longer ours to fight.
            NpcCombatTargetScorer.Candidate<LivingEntity> incumbent =
                    candidateForCombatTarget(level, npc, profile, data, currentTarget, currentTarget);
            if (incumbent == null || (incumbent.engagedElsewhere() && !incumbent.attackingNpc())) {
                npc.setTarget(null);
                npc.getNavigation().stop();
                NpcCombatTaskWatchdog.reset(profile);
                NpcCombatTactics.clearRangedPosition(profile);
                NpcCombatTactics.clearEmergencyRetreat(profile);
                profile.lastAction = incumbent == null
                        ? "disengaged after combat relationship changed"
                        : "stopped pursuing a hostile already engaged elsewhere";
                data.changed();
                return true;
            }
            return false;
        }

        NpcCombatTargetScorer.Candidate<LivingEntity> incumbent = candidates.stream()
                .filter(candidate -> candidate.target() == currentTarget)
                .findFirst().orElse(null);
        if (best.target() == currentTarget
                || !NpcCombatTargetScorer.shouldSwitch(profile, incumbent, best)) return false;

        npc.setTarget(best.target());
        npc.getNavigation().stop();
        NpcCombatTaskWatchdog.reset(profile);
        NpcCombatTactics.clearRangedPosition(profile);
        NpcCombatTactics.clearEmergencyRetreat(profile);
        profile.lastAction = "switched combat focus to " + best.target().getName().getString()
                + " after evaluating multiple threats";
        data.changed();
        return true;
    }

    private static LivingEntity selectBestCombatTarget(ServerLevel level, SmartPlayerEntity npc,
                                                        NpcProfile profile, SmartPlayersSavedData data,
                                                        LivingEntity currentTarget) {
        java.util.List<NpcCombatTargetScorer.Candidate<LivingEntity>> candidates =
                collectCombatCandidates(level, npc, profile, data, currentTarget);
        NpcCombatTargetScorer.Candidate<LivingEntity> best = currentTarget == null
                ? NpcCombatTargetScorer.selectBestImmediateThreat(profile, candidates)
                : NpcCombatTargetScorer.selectBest(profile, candidates);
        return best == null ? null : best.target();
    }

    /** Candidate view for server-side combat diagnostics and GameTests. */
    public static java.util.List<NpcCombatTargetScorer.Candidate<LivingEntity>> previewCombatCandidatesForTesting(
            ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
            SmartPlayersSavedData data, LivingEntity currentTarget) {
        return java.util.List.copyOf(collectCombatCandidates(level, npc, profile, data, currentTarget));
    }

    /** Preview used by the live-world GameTest; follows the same candidate and scoring path as acquisition. */
    public static LivingEntity previewBestCombatTargetForTesting(ServerLevel level, SmartPlayerEntity npc,
                                                                   NpcProfile profile,
                                                                   SmartPlayersSavedData data,
                                                                   LivingEntity currentTarget) {
        return selectBestCombatTarget(level, npc, profile, data, currentTarget);
    }

    private static java.util.List<NpcCombatTargetScorer.Candidate<LivingEntity>> collectCombatCandidates(
            ServerLevel level, SmartPlayerEntity npc, NpcProfile profile, SmartPlayersSavedData data,
            LivingEntity currentTarget) {
        java.util.List<NpcCombatTargetScorer.Candidate<LivingEntity>> candidates = new java.util.ArrayList<>();

        // Keep the broad phase local. A 32-block scan also sees unrelated nearby
        // server activity and can pull an NPC away from a personal objective.
        for (Mob hostile : level.getEntitiesOfClass(Mob.class, npc.getBoundingBox().inflate(16.0D),
                candidate -> candidate != npc && candidate.isAlive() && candidate instanceof Enemy
                        && !(candidate instanceof Piglin)
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            addCombatCandidate(level, npc, profile, data, hostile, currentTarget, candidates);
        }

        for (SmartPlayerEntity other : level.getEntitiesOfClass(SmartPlayerEntity.class,
                npc.getBoundingBox().inflate(16.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            addCombatCandidate(level, npc, profile, data, other, currentTarget, candidates);
        }

        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class,
                npc.getBoundingBox().inflate(16.0D),
                candidate -> !NpcCombatTaskWatchdog.isRejected(profile,
                        candidate.getUUID().toString(), level.getGameTime()))) {
            addCombatCandidate(level, npc, profile, data, player, currentTarget, candidates);
        }

        // Preserve a current target that moved just outside the broad-phase radius;
        // it still competes with nearby attackers instead of being forgotten abruptly.
        if (currentTarget != null && currentTarget.isAlive() && currentTarget.level() == level
                && candidates.stream().noneMatch(candidate -> candidate.target() == currentTarget)) {
            addCombatCandidate(level, npc, profile, data, currentTarget, currentTarget, candidates);
        }
        return candidates;
    }

    private static void addCombatCandidate(ServerLevel level, SmartPlayerEntity npc,
                                           NpcProfile profile, SmartPlayersSavedData data,
                                           LivingEntity target, LivingEntity currentTarget,
                                           java.util.List<NpcCombatTargetScorer.Candidate<LivingEntity>> candidates) {
        NpcCombatTargetScorer.Candidate<LivingEntity> candidate =
                candidateForCombatTarget(level, npc, profile, data, target, currentTarget);
        if (candidate != null) candidates.add(candidate);
    }

    private static NpcCombatTargetScorer.Candidate<LivingEntity> candidateForCombatTarget(
            ServerLevel level, SmartPlayerEntity npc, NpcProfile profile, SmartPlayersSavedData data,
            LivingEntity target, LivingEntity currentTarget) {
        if (target == null || !target.isAlive() || target.level() != level || target == npc) return null;

        NpcCombatTargetScorer.TargetKind kind;
        if (target instanceof Enemy && !(target instanceof Piglin)) {
            kind = NpcCombatTargetScorer.TargetKind.HOSTILE_MOB;
        } else if (target instanceof SmartPlayerEntity other) {
            NpcProfile otherProfile = data.profile(other.getUUID().toString());
            boolean directAttacker = npc.getLastHurtByMob() == other || other.getTarget() == npc;
            if (otherProfile == null || (!NpcClanEngine.isHostileToNpc(data, profile, otherProfile)
                    && !directAttacker)) return null;
            kind = NpcCombatTargetScorer.TargetKind.HOSTILE_NPC;
        } else if (target instanceof ServerPlayer player) {
            boolean directAttacker = npc.getLastHurtByMob() == player;
            if (!NpcClanEngine.isHostileToPlayer(data, profile, player.getUUID())
                    && !directAttacker) return null;
            kind = NpcCombatTargetScorer.TargetKind.HOSTILE_PLAYER;
        } else {
            return null;
        }

        Mob targetMob = target instanceof Mob mob ? mob : null;
        boolean attackingNpc = (targetMob != null && targetMob.getTarget() == npc)
                || npc.getLastHurtByMob() == target;
        boolean engagedElsewhere = targetMob != null && targetMob.getTarget() != null
                && targetMob.getTarget() != npc;
        double maxHealth = Math.max(1.0D, target.getMaxHealth());
        double healthFraction = Math.max(0.0D, Math.min(1.0D, target.getHealth() / maxHealth));
        double distanceSquared = npc.distanceToSqr(target);
        String entityPath = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).getPath();
        int threatRating = NpcCombatTargetScorer.threatRating(
                entityPath, distanceSquared, attackingNpc);
        return new NpcCombatTargetScorer.Candidate<>(target.getUUID().toString(), target, kind,
                distanceSquared, healthFraction, npc.hasLineOfSight(target),
                attackingNpc, engagedElsewhere, target == currentTarget, threatRating);
    }


    private static boolean isCombatOpponent(LivingEntity target) {
        return target instanceof Enemy || target instanceof SmartPlayerEntity
                || target instanceof ServerPlayer;
    }

    private static boolean isHuntable(Animal animal) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType()).getPath();
        return !animal.isBaby() && ("cow".equals(id) || "mooshroom".equals(id)
                || "pig".equals(id) || "sheep".equals(id)
                || "chicken".equals(id) || "rabbit".equals(id));
    }

    private static void maintainHunger(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        long now = level.getGameTime();
        NpcSurvivalNeeds.advanceHunger(profile, now);

        String eaten = NpcSurvivalNeeds.consumeFood(profile);
        boolean healingMeal = false;
        if (eaten.isBlank() && npc.getHealth() <= npc.getMaxHealth() - 4.0F) {
            if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
            long nextHealingMeal = profile.taskCooldowns.getOrDefault(HEALING_FOOD_NEXT_TICK, 0L);
            if (now >= nextHealingMeal) {
                eaten = NpcSurvivalNeeds.consumeFoodForHealing(profile);
                healingMeal = !eaten.isBlank();
            }
        }
        if (!eaten.isBlank()) {
            npc.heal(NpcSurvivalNeeds.HEALTH_PER_MEAL);
            if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
            profile.taskCooldowns.put(HEALING_FOOD_NEXT_TICK, now + FOOD_EAT_COOLDOWN_TICKS);
            profile.lastAction = healingMeal
                    ? "ate " + eaten + " to recover health" : "ate " + eaten;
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

    public static void onAttackHit(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null) return;
        NpcCombatAttackTiming.recordMeleeHit(profile, level.getGameTime());
        if (profile.equippedTool == null || !profile.equippedTool.endsWith("_sword")) {
            data.changed();
            return;
        }
        damageTool(npc, profile);
        craftTools(profile);
        equipTool(npc, profile);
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
        // LivingDamageEvent.Post may be delivered after LivingDeathEvent. Never let
        // the still-equipped corpse write its old armor back into the freshly detached
        // profile/death-drop snapshot after the NPC has transitioned to dead.
        if (profile == null || !profile.alive || npc.isDeadOrDying()) return;
        if (!npc.isSmartPlayersEquipmentInitialized()) {
            restoreEquipment(npc, profile);
            data.changed();
            return;
        }
        syncArmorSlot(npc, profile, EquipmentSlot.HEAD, "helmet");
        syncArmorSlot(npc, profile, EquipmentSlot.CHEST, "chestplate");
        syncArmorSlot(npc, profile, EquipmentSlot.LEGS, "leggings");
        syncArmorSlot(npc, profile, EquipmentSlot.FEET, "boots");
        NpcCombatShield.syncEquipment(npc, profile);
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

    private static boolean isTargetResource(ServerLevel level, SmartPlayerEntity npc,
                                             BlockPos position, NpcProfile profile) {
        BlockState state = level.getBlockState(position);
        if (profile.treeHarvestActive && NpcTreeHarvestSession.isCurrent(profile, position)) {
            return state.is(BlockTags.LOGS)
                    && !SmartPlayersSavedData.get(level.getServer()).isPlayerPlacedBlock(
                            level.dimension().identifier().toString(), position);
        }
        if (isNetherDescentBlockTarget(level, npc, position, profile)) return true;
        if (NpcRecipeCrafting.needsSugarCane(profile) && state.is(Blocks.SUGAR_CANE)) return true;
        String resourcePath = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        if (NpcStrategicPlanner.needsWoodForPickaxe(profile) && state.is(BlockTags.LOGS)
                && isHarvestableTreeLog(level, npc, position)) return true;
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
        return state.is(BlockTags.LOGS) && isHarvestableTreeLog(level, npc, position)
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
        boolean professionMinerSearch = "miner".equals(profile.profession)
                && NpcToolCrafting.isPickaxe(profile.equippedTool);
        boolean verticalResourceSearch = needsFuel || strategicIronSearch
                || enchantingDiamondSearch || professionMinerSearch;
        int searchRadius = verticalResourceSearch ? 8 : SEARCH_RADIUS;
        // Diamond/iron ore and furnace fuel may be far below a surface NPC. Scan only
        // already-loaded vertical columns, and require a horizontal mining face.
        int minY = verticalResourceSearch
                ? Math.max(level.getMinY() + 1, origin.getY() - ORE_SEARCH_VERTICAL_RADIUS)
                : Math.max(level.getMinY() + 1, origin.getY() - 8);
        int maxY = verticalResourceSearch
                ? Math.min(level.getMaxY() - 1, origin.getY() + ORE_SEARCH_VERTICAL_RADIUS)
                : Math.min(level.getMaxY() - 1, origin.getY() + 3);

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
                    SmartPlayersSavedData worldData = SmartPlayersSavedData.get(level.getServer());
                    if (worldData.isPlayerPlacedBlock(level.dimension().identifier().toString(), candidate)
                            || isNearKnownNpcStructure(worldData, level.dimension().identifier().toString(), candidate)
                            || hasNearbyBuiltStructure(level, worldData, candidate, candidate)) continue;
                    if (verticalResourceSearch && !hasMiningFace(level, candidate)) continue;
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

    /** Read-only GameTest hook for verifying vertical stone discovery. */
    public static BlockPos previewNearestStoneForTesting(ServerLevel level, SmartPlayerEntity npc) {
        return level == null || npc == null ? null
                : findNearestStone(level, npc, npc.blockPosition());
    }

    /** Read-only GameTest hook for verifying vertical ore discovery for a miner. */
    public static BlockPos previewNearestOreForTesting(ServerLevel level, SmartPlayerEntity npc,
                                                        NpcProfile profile) {
        return level == null || npc == null || profile == null ? null
                : findNearestOre(level, npc, npc.blockPosition(), profile);
    }

    private static BlockPos findNearestStone(ServerLevel level, SmartPlayerEntity npc, BlockPos origin) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        String dimension = level.dimension().identifier().toString();
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(dimension, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -32; dy <= 32; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate) || !level.getBlockState(candidate).is(Blocks.STONE)
                            || npc.isRejectedTargetLog(candidate, level.getGameTime())
                            || data.isPlayerPlacedBlock(dimension, candidate)
                            || isNearKnownNpcStructure(data, dimension, candidate)
                            || isBuiltStructureMarker(level.getBlockState(candidate))
                            || !hasMiningFace(level, candidate)) continue;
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

    private record NetherDescentStep(BlockPos feetPosition, BlockPos blockToMine) {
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

    /** Test-facing locator for a loaded, supported and hazard-free descent block. */
    public static BlockPos findSafeNetherDescentTarget(ServerLevel level, SmartPlayerEntity npc,
                                                       BlockPos origin, NpcProfile profile) {
        BlockPos debrisTarget = findNearestAncientDebris(level, npc, origin);
        NetherDescentStep step = findSafeNetherDescentStep(
                level, npc, origin, profile, debrisTarget);
        return step == null ? null : step.blockToMine();
    }

    /** Test-facing locator for the next lower feet cell after its doorway has been cleared. */
    public static BlockPos findSafeNetherDescentPosition(ServerLevel level, SmartPlayerEntity npc,
                                                         BlockPos origin, NpcProfile profile) {
        BlockPos debrisTarget = findNearestAncientDebris(level, npc, origin);
        NetherDescentStep step = findSafeNetherDescentStep(
                level, npc, origin, profile, debrisTarget);
        return step == null || step.blockToMine() != null ? null : step.feetPosition();
    }

    private static boolean isNetherDescentBlockTarget(ServerLevel level, SmartPlayerEntity npc,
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

    /**
     * Ancient debris is concentrated deep in the Nether rather than beside the roof-level
     * expedition waypoint. Search its actual generation band separately, but only in
     * already-loaded chunks and only while a diamond-tier pickaxe can mine it.
     */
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

    /** Read-only GameTest hook for verifying the same live tree scan used by the brain. */
    public static BlockPos previewNearestLogForTesting(ServerLevel level, SmartPlayerEntity npc) {
        if (level == null || npc == null) return null;
        return findNearestLog(level, npc, npc.blockPosition());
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

                // Search a real 3-D volume around the NPC. The old -3..+8 window
                // silently ignored trees on hills, below caves and tall canopies.
                for (int dy = -TREE_SEARCH_VERTICAL_RADIUS; dy <= TREE_SEARCH_VERTICAL_RADIUS; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(BlockTags.LOGS)) continue;
                    BlockPos below = candidate.below();
                    if (level.hasChunkAt(below) && level.getBlockState(below).is(BlockTags.LOGS)) continue;
                    if (npc.isRejectedTargetLog(candidate, level.getGameTime())
                            || !isHarvestableTreeLog(level, npc, candidate)) continue;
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

    /**
     * Accept a natural tree trunk, not every arbitrary log-shaped building block.
     * The short air gap below the lowest remaining log is intentional: it lets an NPC
     * keep harvesting a tree from the bottom upward after its first log was removed.
     */
    static boolean isHarvestableTreeLog(ServerLevel level, SmartPlayerEntity npc,
                                         BlockPos position) {
        if (level == null || position == null || !level.hasChunkAt(position)
                || !level.getBlockState(position).is(BlockTags.LOGS)) return false;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        String dimension = level.dimension().identifier().toString();
        if (data.isPlayerPlacedBlock(dimension, position)) return false;

        BlockPos root = position;
        for (int depth = 0; depth < TREE_MAX_TRUNK_HEIGHT; depth++) {
            BlockPos below = root.below();
            if (!level.hasChunkAt(below) || !level.getBlockState(below).is(BlockTags.LOGS)) break;
            root = below;
        }

        BlockPos ground = root.below();
        int stumpGap = 0;
        while (stumpGap <= TREE_MAX_STUMP_GAP && level.hasChunkAt(ground)
                && level.getBlockState(ground).isAir()) {
            ground = ground.below();
            stumpGap++;
        }
        if (stumpGap > TREE_MAX_STUMP_GAP || !level.hasChunkAt(ground)
                || !isNaturalTreeSoil(level.getBlockState(ground))) return false;

        BlockPos top = root;
        for (int height = 0; height < TREE_MAX_TRUNK_HEIGHT; height++) {
            BlockPos above = top.above();
            if (!level.hasChunkAt(above) || !level.getBlockState(above).is(BlockTags.LOGS)) break;
            top = above;
        }
        if (!hasNaturalTreeCanopy(level, data, top)) return false;
        if (isNearKnownNpcStructure(data, dimension, root)
                || hasNearbyBuiltStructure(level, data, root, top)) return false;
        return true;
    }

    /**
     * A captured tree may have branches touching a house even when the trunk root itself
     * is outside the structure radius. Apply the same structure-protection rules to every
     * queued log component, not only to the initial target.
     */
    static boolean isProtectedTreeHarvestLog(ServerLevel level, BlockPos position) {
        if (level == null || position == null || !level.hasChunkAt(position)) return true;
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        String dimension = level.dimension().identifier().toString();
        return data.isPlayerPlacedBlock(dimension, position)
                || isNearKnownNpcStructure(data, dimension, position)
                || hasNearbyBuiltStructure(level, data, position, position);
    }

    private static boolean isNaturalTreeSoil(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)
                || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.PODZOL) || state.is(Blocks.MYCELIUM)
                || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.MUD)
                || state.is(Blocks.CRIMSON_NYLIUM) || state.is(Blocks.WARPED_NYLIUM)
                || state.is(Blocks.SOUL_SOIL);
    }

    private static boolean hasNaturalTreeCanopy(ServerLevel level, SmartPlayersSavedData data,
                                                BlockPos top) {
        String dimension = level.dimension().identifier().toString();
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -2; dy <= 8; dy++) {
                    BlockPos foliage = top.offset(dx, dy, dz);
                    if (!level.hasChunkAt(foliage)
                            || data.isPlayerPlacedBlock(dimension, foliage)) continue;
                    BlockState foliageState = level.getBlockState(foliage);
                    if (foliageState.is(BlockTags.LEAVES)
                            || foliageState.is(Blocks.NETHER_WART_BLOCK)
                            || foliageState.is(Blocks.WARPED_WART_BLOCK)) return true;
                }
            }
        }
        return false;
    }

    private static boolean isNearKnownNpcStructure(SmartPlayersSavedData data,
                                                   String dimension, BlockPos position) {
        for (NpcProfile owner : data.profiles.values()) {
            if (owner == null) continue;
            String ownerDimension = owner.homeDimensionId;
            if (ownerDimension == null || ownerDimension.isBlank()) ownerDimension = owner.dimensionId;
            if (ownerDimension != null && !ownerDimension.isBlank()
                    && !ownerDimension.equals(dimension)) continue;

            if (owner.homeBuilt && isInsideStructureArea(position,
                    owner.homeX, owner.homeY, owner.homeZ, 8, 24)) return true;

            if (NpcConstructionManager.active(owner)) {
                BlockPos construction = NpcConstructionManager.site(owner);
                if (construction != null && isInsideStructureArea(position,
                        construction.getX(), construction.getY(), construction.getZ(), 8, 24)) return true;
            }

            if (owner.structureSites == null) continue;
            for (String encoded : owner.structureSites.values()) {
                if (encoded == null || !(encoded.startsWith("built|")
                        || encoded.startsWith("pending|"))) continue;
                String[] parts = encoded.split("\\|", -1);
                if (parts.length != 4) continue;
                try {
                    int x = Integer.parseInt(parts[1]);
                    int y = Integer.parseInt(parts[2]);
                    int z = Integer.parseInt(parts[3]);
                    if (isInsideStructureArea(position, x, y, z, 8, 20)) return true;
                } catch (NumberFormatException ignored) {
                    // Ignore legacy/corrupt markers; they are not safe structure coordinates.
                }
            }
        }
        return false;
    }

    private static boolean isInsideStructureArea(BlockPos position, int centerX, int centerY,
                                                 int centerZ, int horizontalRadius, int verticalRadius) {
        return Math.abs((long) position.getX() - centerX) <= horizontalRadius
                && Math.abs((long) position.getZ() - centerZ) <= horizontalRadius
                && Math.abs((long) position.getY() - centerY) <= verticalRadius;
    }

    /**
     * Conservative local structure recognition protects untracked village houses too.
     * Player-placed blocks, plank walls/floors, doors, beds and furniture all make a
     * nearby log a building component rather than a tree resource.
     */
    private static boolean hasNearbyBuiltStructure(ServerLevel level, SmartPlayersSavedData data,
                                                   BlockPos root, BlockPos top) {
        String dimension = level.dimension().identifier().toString();
        int minY = Math.max(level.getMinY() + 1, root.getY() - 1);
        int maxY = Math.min(level.getMaxY() - 1, Math.min(top.getY() + 3, root.getY() + 8));
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int y = minY; y <= maxY; y++) {
                    BlockPos nearby = new BlockPos(root.getX() + dx, y, root.getZ() + dz);
                    if (!level.hasChunkAt(nearby)) continue;
                    if (data.isPlayerPlacedBlock(dimension, nearby)
                            || isBuiltStructureMarker(level.getBlockState(nearby))) return true;
                }
            }
        }
        return false;
    }

    private static boolean isBuiltStructureMarker(BlockState state) {
        if (state.is(BlockTags.PLANKS)) return true;
        String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return path.endsWith("_door") || path.endsWith("_trapdoor")
                || path.endsWith("_stairs") || path.endsWith("_slab")
                || path.endsWith("_fence") || path.endsWith("_wall")
                || path.endsWith("_bed") || "glass".equals(path) || "glass_pane".equals(path)
                || "crafting_table".equals(path) || "chest".equals(path) || "barrel".equals(path)
                || "furnace".equals(path) || "smoker".equals(path)
                || "blast_furnace".equals(path) || "lantern".equals(path);
    }

    private static boolean hasMiningFace(ServerLevel level, BlockPos target) {
        if (hasHorizontalMiningFace(level, target)) return true;
        BlockPos above = target.above();
        if (level.hasChunkAt(above) && level.hasChunkAt(above.above())
                && level.getBlockState(above).isAir()
                && level.getBlockState(above.above()).isAir()) return true;

        // A miner can also work an exposed block one step above or below a side approach.
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            for (int dy = -1; dy <= 1; dy++) {
                BlockPos feet = target.relative(direction).offset(0, dy, 0);
                if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())) continue;
                if (level.getBlockState(feet).isAir() && level.getBlockState(feet.above()).isAir()) return true;
            }
        }
        return false;
    }
    private static boolean isAdjacentApproach(BlockPos approach, BlockPos target) {
        return approach != null && target != null && approach.getY() == target.getY()
                && Math.abs(approach.getX() - target.getX())
                + Math.abs(approach.getZ() - target.getZ()) == 1;
    }

    private static void moveToPositionIfNeeded(SmartPlayerEntity npc, BlockPos target, double speed) {
        if (npc.level() instanceof ServerLevel level) {
            NpcProfile profile = SmartPlayersSavedData.get(level.getServer()).profile(npc.getUUID().toString());
            if (profile != null) {
                NpcPathfindingEngine.navigateToPosition(level, npc, profile, target, speed);
                return;
            }
        }
        Path current = npc.getNavigation().getPath();
        if (npc.getNavigation().isDone() || current == null || !target.equals(current.getTarget())) {
            npc.getNavigation().moveTo(target.getX() + 0.5D, target.getY(),
                    target.getZ() + 0.5D, speed);
        }
    }

    private static void moveToEntityIfNeeded(SmartPlayerEntity npc, ItemEntity target, double speed) {
        if (npc.level() instanceof ServerLevel level) {
            NpcProfile profile = SmartPlayersSavedData.get(level.getServer()).profile(npc.getUUID().toString());
            if (profile != null) {
                NpcPathfindingEngine.navigateToEntity(level, npc, profile, target, speed);
                return;
            }
        }
        Path current = npc.getNavigation().getPath();
        if (npc.getNavigation().isDone() || current == null
                || !target.blockPosition().equals(current.getTarget())) {
            npc.getNavigation().moveTo(target, speed);
        }
    }

    private static BlockPos findReachableApproach(ServerLevel level, SmartPlayerEntity npc,
                                                   BlockPos target, NpcProfile profile) {
        if (isNetherDescentBlockTarget(level, npc, target, profile)) return npc.blockPosition();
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
        NpcExplorationPlanner.tickLive(level, npc, profile);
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
                int score = NpcItemPickupPolicy.score(itemId, profile);
                boolean emergencyFood = profile.hunger <= 65 && NpcProfile.isFood(itemId);
                if (emergencyFood) score += 60;
                if (score < 24 || (!emergencyFood && !profile.canAddStack(candidate.getItem()))) continue;
                double itemDistance = npc.distanceToSqr(candidate);
                // The route engine decides whether it can walk, jump, clear or scaffold to this drop.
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
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToEntity(
                    level, npc, profile, target, 1.05D);
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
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
