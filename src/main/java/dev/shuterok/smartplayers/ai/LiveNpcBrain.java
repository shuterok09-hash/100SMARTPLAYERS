package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.ai.NpcTaskPlanner;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcClanEngine;
import dev.shuterok.smartplayers.sim.NpcConstructionManager;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.sim.NpcFarming;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcEquipmentProgression;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import dev.shuterok.smartplayers.sim.NpcShearingTask;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import dev.shuterok.smartplayers.sim.NpcSurvivalNeeds;
import dev.shuterok.smartplayers.sim.WorldBoundaryWalls;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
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

        NpcLootCollection.materializePendingDrops(level, npc.blockPosition(), profile, data);
        if (!npc.isSmartPlayersEquipmentInitialized()) restoreEquipment(npc, profile);
        long now = level.getGameTime();
        NpcStrategicPlanner.refresh(profile, now);
        craftFood(profile);
        craftTools(profile);
        equipTool(npc, profile);
        NpcArmorCrafting.craftBestArmor(profile);
        NpcStrategicPlanner.refresh(profile, now);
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
        NpcNetherExpedition.preparePortalMaterials(level, npc, profile);
        NpcNetherExpedition.maintainPiglinBarter(level, npc, profile, now);
        NpcActionExecutor.Result combatAction = NpcCombatActionExecutor.execute(
                level, npc, profile, data, now);
        if (combatAction.handled()) return;

        NpcActionExecutor.Result commandAction = NpcCommandActionExecutor.execute(
                level, npc, profile, now);
        if (commandAction.handled()) return;
        NpcActionExecutor.Result pickupAction = NpcPickupActionExecutor.execute(
                level, npc, profile, data, now);
        if (pickupAction.handled()) return;

        int foodReserve = "farmer".equals(profile.profession) ? 4 : 2;
        int foodThreshold = "farmer".equals(profile.profession) ? 80 : 65;
        boolean needsFood = profile.hunger < foodThreshold && profile.totalFood() < foodReserve;
        // Loaded NPCs bypass the virtual simulation while players are nearby. Give the
        // live brain the missing first-home objective so they do not gather forever.
        boolean needsStarterHome = atHomeDimension && !profile.homeBuilt && !profile.virtualHomePending
                && now >= profile.nextHomeBuildAttempt
                && NpcHouseBuilder.nextAffordableTier(profile) == 1;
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
        boolean inventoryHasRoom = profile.hasInventorySpace();
        NpcDecisionController.Decision goalDecision = NpcDecisionController.decide(profile, now,
                new NpcDecisionController.Candidate("food", needsFood ? (profile.hunger <= 20 ? 160 : 92) : -1),
                new NpcDecisionController.Candidate("nether_expedition",
                        NpcNetherExpedition.needsExecution(level, profile) ? 138 : -1),
                new NpcDecisionController.Candidate("construction",
                        atHomeDimension && (NpcHouseBuilder.isConstructing(profile)
                                || NpcSettlementBuilder.isConstructing(profile)) ? 100 : -1),
                new NpcDecisionController.Candidate("starter_home", needsStarterHome ? 94 : -1),
                new NpcDecisionController.Candidate("home_furnishing", needsFurnishing ? 74 : -1),
                new NpcDecisionController.Candidate("house_upgrade", needsHouseUpgrade ? 56 : -1),
                new NpcDecisionController.Candidate("smelting", needsSmelting ? 72 : -1),
                new NpcDecisionController.Candidate("strategic_progression",
                        NpcStrategicPlanner.liveTaskPriority(level, profile)),
                new NpcDecisionController.Candidate("crafting", needsCrafting ? 70 : -1),
                new NpcDecisionController.Candidate("equipment_work", needsEquipmentWork ? 58 : -1),
                new NpcDecisionController.Candidate("enchanting", needsEnchanting ? 52 : -1),
                new NpcDecisionController.Candidate("facility_build", needsFacility ? 44 : -1),
                new NpcDecisionController.Candidate("stable", needsStable ? 38 : -1),
                new NpcDecisionController.Candidate("resource_gather", inventoryHasRoom ? 34 : -1),
                new NpcDecisionController.Candidate("explore", 1));
        String selectedTask = goalDecision.taskId();

        NpcActionExecutor.Result netherAction = NpcNetherExpeditionActionExecutor.execute(
                level, npc, profile, data, now, selectedTask);
        if (netherAction.handled()) return;

        if ("construction".equals(selectedTask) && atHomeDimension
                && (NpcHouseBuilder.isConstructing(profile) || NpcSettlementBuilder.isConstructing(profile))) {
            NpcActionExecutor.executeConstructionTask(level, npc, profile, data, now);
            return;
        }
        NpcActionExecutor.Result constructionProject = NpcActionExecutor.executeConstructionProject(
                level, npc, profile, data, now, selectedTask,
                ("starter_home".equals(selectedTask) && needsStarterHome)
                        || ("house_upgrade".equals(selectedTask) && needsHouseUpgrade)
                        || ("facility_build".equals(selectedTask) && needsFacility));
        if (constructionProject.handled()) return;

        NpcActionExecutor.Result furnishingAction = NpcHomeFurnishingActionExecutor.execute(
                level, npc, profile, data, now, selectedTask, needsFurnishing);
        if (furnishingAction.handled()) return;

        BlockPos stationWork = switch (selectedTask) {
            case "stable" -> stableWork;
            case "crafting" -> craftingWork;
            case "smelting" -> furnaceWork;
            case "equipment_work" -> equipmentWork;
            case "enchanting" -> enchantingWork;
            default -> null;
        };
        boolean stationEligible = switch (selectedTask) {
            case "stable" -> needsStable;
            case "crafting" -> needsCrafting;
            case "smelting" -> needsSmelting;
            case "equipment_work" -> needsEquipmentWork;
            case "enchanting" -> needsEnchanting;
            default -> false;
        };
        NpcActionExecutor.Result stationAction = NpcActionExecutor.executeStationTask(
                level, npc, profile, data, now, selectedTask, stationWork, stationEligible);
        if (stationAction.handled()) return;

        NpcActionExecutor.Result foodAction = NpcFoodActionExecutor.execute(
                level, npc, profile, data, now, selectedTask, needsFood);
        if (foodAction.handled()) return;

        // Do not break natural blocks when the persistent inventory has no room for drops.
        if (!inventoryHasRoom) {
            npc.setTargetLog(null);
            wanderNearby(level, npc, profile);
            return;
        }

        NpcResourceTargetPlanner.Selection resourceSelection = NpcResourceTargetPlanner.select(
                level, npc, profile, data, now, selectedTask);
        if (resourceSelection.handled()) return;
        BlockPos target = resourceSelection.target();
        if (target == null) {
            wanderNearby(level, npc, profile);
            return;
        }

        NpcActionExecutor.Result resourceAction = NpcResourceActionExecutor.execute(
                level, npc, profile, data, now, selectedTask, target);
        if (resourceAction.handled()) return;
    }

    static boolean acquireHostileTarget(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile, SmartPlayersSavedData data) {
        if (NpcWatchtowerDefense.acquireThreat(level, npc, profile)) return true;
        if (acquireNearbyHostile(level, npc, profile)) return true;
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

        // Nether-only acquisition for hostile Enemy classes outside Monster (Hoglins,
        // Ghasts and other flying/brain-driven threats). The Overworld keeps the proven
        // Monster target goal and the generic scan never selects ordinary Piglins.
        if (NpcDimensionPolicy.isNether(level.dimension().identifier().toString())) {
        for (Mob hostile : level.getEntitiesOfClass(Mob.class, npc.getBoundingBox().inflate(32.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && candidate instanceof Enemy
                        && !(candidate instanceof Monster)
                        && !(candidate instanceof Piglin)
                        && (candidate.getTarget() == null || candidate.getTarget() == npc)
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            npc.setTarget(hostile);
            profile.lastAction = "engaging hostile " + hostile.getName().getString();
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


    /**
     * Only nearby or actively attacking hostiles may interrupt normal work. The
     * combat evaluator decides whether to fight or retreat before a target is assigned.
     */
    private static boolean acquireNearbyHostile(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile) {
        for (Mob hostile : level.getEntitiesOfClass(Mob.class, npc.getBoundingBox().inflate(10.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && candidate instanceof Enemy
                        && (candidate.getTarget() == null || candidate.getTarget() == npc)
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            boolean directThreat = hostile.getTarget() == npc;
            if (!directThreat && npc.distanceToSqr(hostile) > 9.0D) continue;
            NpcCombatEvaluator.Decision decision = NpcCombatEvaluator.evaluate(level, npc, hostile);
            if (decision == NpcCombatEvaluator.Decision.IGNORE) continue;
            npc.setTarget(hostile);
            profile.lastAction = decision == NpcCombatEvaluator.Decision.RETREAT
                    ? "noticed a dangerous hostile and prepared to retreat"
                    : "engaging a nearby hostile that is safe to fight";
            return true;
        }
        return false;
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

    static void craftTools(NpcProfile profile) {
        NpcToolCrafting.craftBestTool(profile);
    }

    static void equipTool(SmartPlayerEntity npc, NpcProfile profile) {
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
        if (profile == null || profile.equippedTool == null
                || !profile.equippedTool.endsWith("_sword")) return;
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























    /** Test-facing locator for a loaded, supported and hazard-free descent block. */
    public static BlockPos findSafeNetherDescentTarget(ServerLevel level, SmartPlayerEntity npc,
                                                       BlockPos origin, NpcProfile profile) {
        return NpcResourceTargetPlanner.findSafeNetherDescentTarget(level, npc, origin, profile);
    }

    /** Test-facing locator for the next lower feet cell after its doorway has been cleared. */
    public static BlockPos findSafeNetherDescentPosition(ServerLevel level, SmartPlayerEntity npc,
                                                         BlockPos origin, NpcProfile profile) {
        return NpcResourceTargetPlanner.findSafeNetherDescentPosition(level, npc, origin, profile);
    }







    /**
     * Ancient debris is concentrated deep in the Nether rather than beside the roof-level
     * expedition waypoint. Search its actual generation band separately, but only in
     * already-loaded chunks and only while a diamond-tier pickaxe can mine it.
     */




    private static void craftFood(NpcProfile profile) {
        if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
    }









    private static void wanderNearby(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        NpcExplorationPlanner.tickLive(level, npc, profile);
    }


}
