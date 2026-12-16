package dev.shuterok.smartplayers.test;

import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import dev.shuterok.smartplayers.ai.NpcGoalScorer;
import dev.shuterok.smartplayers.ai.NpcTreeHarvestSession;
import dev.shuterok.smartplayers.ai.NpcPathfindingEngine;
import dev.shuterok.smartplayers.event.CommonEvents;
import dev.shuterok.smartplayers.ai.NpcCombatEngagement;
import dev.shuterok.smartplayers.ai.NpcRangedCombat;
import dev.shuterok.smartplayers.ai.NpcCombatTactics;
import dev.shuterok.smartplayers.ai.NpcCombatEnvironmentTactics;
import dev.shuterok.smartplayers.ai.NpcTaskPlanner;
import dev.shuterok.smartplayers.ai.NpcCombatTargetScorer;
import dev.shuterok.smartplayers.ai.NpcCombatShield;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcHouseArchitecture;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcShearingTask;
import dev.shuterok.smartplayers.sim.NpcRespawnManager;
import dev.shuterok.smartplayers.sim.NpcSurvivalNeeds;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.market.NpcMarketplace;
import dev.shuterok.smartplayers.market.NpcSettlementStorage;
import net.minecraft.world.entity.animal.sheep.Sheep;
import dev.shuterok.smartplayers.sim.NpcFarming;
import dev.shuterok.smartplayers.sim.NpcConstructionManager;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcSimulation;
import dev.shuterok.smartplayers.sim.WorldBoundaryWalls;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.item.enchantment.Enchantments;
import dev.shuterok.smartplayers.sim.NpcEquipmentProgression;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import com.mojang.brigadier.tree.RootCommandNode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.border.WorldBorder;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Runtime smoke tests. Unlike the JUnit policy tests, these only pass after a real
 * NeoForge GameTestServer has booted, loaded a world and run the mod lifecycle.
 */
public final class ModGameTests {
    private static volatile RootCommandNode<CommandSourceStack> registeredCommandRoot;

    private static final DeferredRegister<Consumer<GameTestHelper>> TEST_FUNCTIONS =
            DeferredRegister.create(BuiltInRegistries.TEST_FUNCTION, SmartPlayersMod.MOD_ID);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> POPULATION =
            TEST_FUNCTIONS.register("world_population", () -> ModGameTests::verifyPopulation);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> ENTITY =
            TEST_FUNCTIONS.register("npc_entity_spawn", () -> ModGameTests::verifyEntitySpawn);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMBAT_RETALIATION =
            TEST_FUNCTIONS.register("npc_combat_retaliation", () -> ModGameTests::verifyCombatRetaliation);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMBAT_TARGET_SELECTION =
            TEST_FUNCTIONS.register("npc_combat_multi_threat_target_selection",
                    () -> ModGameTests::verifyCombatMultiThreatTargetSelection);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> RANGED_COMBAT =
            TEST_FUNCTIONS.register("npc_ranged_combat", () -> ModGameTests::verifyRangedCombat);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> RANGED_TACTICS =
            TEST_FUNCTIONS.register("npc_ranged_combat_flanking", () -> ModGameTests::verifyRangedCombatFlanking);
    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> PROJECTILE_EVASION =
            TEST_FUNCTIONS.register("npc_smartbrainlib_projectile_evasion", () -> ModGameTests::verifySmartBrainProjectileEvasion);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMBAT_EXPERIENCE =
            TEST_FUNCTIONS.register("npc_combat_experience", () -> ModGameTests::verifyCombatExperience);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMMANDS =
            TEST_FUNCTIONS.register("command_registration", () -> ModGameTests::verifyCommands);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> PERSISTENCE =
            TEST_FUNCTIONS.register("saved_data_round_trip", () -> ModGameTests::verifyPersistence);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> TICK =
            TEST_FUNCTIONS.register("simulation_ticks", () -> ModGameTests::verifySimulationTicks);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> SIMULATION_SOAK =
            TEST_FUNCTIONS.register("npc_100_profile_survival_soak", () -> ModGameTests::verifySimulationSoak);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> LIVE_SURVIVAL =
            TEST_FUNCTIONS.register("npc_live_starvation_and_food_rescue",
                    () -> ModGameTests::verifyLiveStarvationAndFoodRescue);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMBAT_BACKGROUND_EXCLUSION =
            TEST_FUNCTIONS.register("npc_combat_excludes_background_jobs",
                    () -> ModGameTests::verifyCombatExcludesBackgroundJobs);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_PVP_RELATIONS =
            TEST_FUNCTIONS.register("npc_pvp_respects_clans_and_retaliates",
                    () -> ModGameTests::verifyNpcPvpRelations);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> RESOURCE_TASK_RELEASE =
            TEST_FUNCTIONS.register("npc_releases_empty_resource_tasks",
                    () -> ModGameTests::verifyEmptyResourceTaskRelease);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> SHIELD_COUNTER_WINDOW =
            TEST_FUNCTIONS.register("npc_shield_counterattack_windows",
                    () -> ModGameTests::verifyShieldCounterWindows);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMBAT_ENVIRONMENT_FLANK =
            TEST_FUNCTIONS.register("npc_combat_environment_flank", () -> ModGameTests::verifyCombatEnvironmentFlank);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> COMBAT_COVER_PEEK =
            TEST_FUNCTIONS.register("npc_combat_cover_peek_sequence", () -> ModGameTests::verifyCombatCoverPeek);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> SETTLEMENT_STORAGE_LIVE =
            TEST_FUNCTIONS.register("npc_settlement_storage_live_planner", () -> ModGameTests::verifySettlementStoragePlanner);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> LIVE_DEATH_COMPONENTS =
            TEST_FUNCTIONS.register("npc_live_death_preserves_equipment_components",
                    () -> ModGameTests::verifyLiveDeathPreservesEquipmentComponents);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> DEATH_RESPAWN =
            TEST_FUNCTIONS.register("npc_death_respawn_recovery", () -> ModGameTests::verifyDeathRespawnRecovery);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> GROUND_PICKUP =
            TEST_FUNCTIONS.register("npc_ground_item_pickup", () -> ModGameTests::verifyGroundItemPickup);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> STRATEGIC_RETARGET =
            TEST_FUNCTIONS.register("npc_strategic_resource_retarget", () -> ModGameTests::verifyStrategicResourceRetarget);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_OBSTACLE =
            TEST_FUNCTIONS.register("npc_navigation_clears_natural_obstacle",
                    () -> ModGameTests::verifyNavigationClearsNaturalObstacle);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_PROGRESS =
            TEST_FUNCTIONS.register("npc_navigation_requires_approach_progress",
                    () -> ModGameTests::verifyNavigationProgressRequiresApproach);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_REJECTION_MEMORY =
            TEST_FUNCTIONS.register("npc_navigation_remembers_rejected_resources",
                    () -> ModGameTests::verifyRejectedTargetMemory);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_SCAFFOLD =
            TEST_FUNCTIONS.register("npc_navigation_places_real_scaffold",
                    () -> ModGameTests::verifyNavigationPlacesRealScaffold);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_LONG_RANGE =
            TEST_FUNCTIONS.register("npc_navigation_reachable_waypoint",
                    () -> ModGameTests::verifyLongRangeWaypointSelection);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_SAFETY =
            TEST_FUNCTIONS.register("npc_navigation_environmental_safety",
                    () -> ModGameTests::verifyNavigationEnvironmentalSafety);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_VERTICAL =
            TEST_FUNCTIONS.register("npc_navigation_jump_and_safe_drop",
                    () -> ModGameTests::verifyNavigationJumpAndSafeDrop);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NAVIGATION_RETARGET =
            TEST_FUNCTIONS.register("npc_navigation_live_goal_retarget",
                    () -> ModGameTests::verifyNavigationLiveGoalRetarget);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> LIVE_TREE_ROUTE =
            TEST_FUNCTIONS.register("npc_live_tree_route_and_harvest",
                    () -> ModGameTests::verifyLiveTreeRouteAndHarvest);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> TREE_SESSION_SAFETY =
            TEST_FUNCTIONS.register("npc_tree_harvest_session_safety",
                    () -> ModGameTests::verifyTreeHarvestSessionSafety);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> VERTICAL_RESOURCE_PROTECTION =
            TEST_FUNCTIONS.register("npc_vertical_resource_search_and_house_protection",
                    () -> ModGameTests::verifyVerticalResourceSearchAndTreeProtection);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> FULL_INVENTORY_LOOT_OVERFLOW =
            TEST_FUNCTIONS.register("npc_full_inventory_loot_overflow", () -> ModGameTests::verifyLootOverflow);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_ENCHANTING =
            TEST_FUNCTIONS.register("npc_enchanting_progression", () -> ModGameTests::verifyEnchantingProgression);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_ENCHANTING_MATERIALS =
            TEST_FUNCTIONS.register("npc_enchanting_material_crafting", () -> ModGameTests::verifyEnchantingMaterialCrafting);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_EQUIPMENT =
            TEST_FUNCTIONS.register("npc_equipment_anvil_smithing", () -> ModGameTests::verifyEquipmentProgression);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_FURNACE =
            TEST_FUNCTIONS.register("npc_real_furnace_smelting", () -> ModGameTests::verifyRealFurnaceSmelting);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NETHER_PORTAL =
            TEST_FUNCTIONS.register("npc_vanilla_nether_portal_frame", () -> ModGameTests::verifyVanillaNetherPortalFrame);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NETHER_STRUCTURE_SCOUTING =
            TEST_FUNCTIONS.register("npc_nether_structure_bounds", () -> ModGameTests::verifyNetherStructureBounds);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NETHER_PIGLIN_BARTER =
            TEST_FUNCTIONS.register("npc_nether_piglin_barter", () -> ModGameTests::verifyNetherPiglinBarter);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NETHER_DEBRIS_DESCENT =
            TEST_FUNCTIONS.register("npc_nether_safe_debris_descent", () -> ModGameTests::verifyNetherSafeDebrisDescent);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> RICH_INVENTORY =
            TEST_FUNCTIONS.register("npc_rich_itemstack_inventory", () -> ModGameTests::verifyRichInventory);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> HOUSE_BUILDER =
            TEST_FUNCTIONS.register("npc_house_builder", () -> ModGameTests::verifyHouseBuilder);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> BIOME_HOUSE_ARCHITECTURE =
            TEST_FUNCTIONS.register("npc_biome_house_architecture",
                    () -> ModGameTests::verifyBiomeHouseArchitecture);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> LIVE_STARTER_HOME =
            TEST_FUNCTIONS.register("npc_live_starter_home_progression",
                    () -> ModGameTests::verifyLiveStarterHomeProgression);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> LIVE_AUTONOMY_HOME =
            TEST_FUNCTIONS.register("npc_live_autonomous_home_build",
                    () -> ModGameTests::verifyLiveAutonomousHomeBuild);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> HOME_FURNISHING =
            TEST_FUNCTIONS.register("npc_home_furnishing", () -> ModGameTests::verifyHomeFurnishing);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_SHEARING =
            TEST_FUNCTIONS.register("npc_shearing_for_bedding", () -> ModGameTests::verifyNpcShearing);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> NPC_BARGAIN =
            TEST_FUNCTIONS.register("npc_bargain_auction_purchase", () -> ModGameTests::verifyNpcBargainPurchase);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> SETTLEMENT_BUILDER =
            TEST_FUNCTIONS.register("npc_settlement_builder", () -> ModGameTests::verifySettlementBuilder);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> SITE_CLEARING =
            TEST_FUNCTIONS.register("npc_site_clearing_protection", () -> ModGameTests::verifySiteClearingProtection);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> FARM_CYCLE =
            TEST_FUNCTIONS.register("npc_farmstead_cycle", () -> ModGameTests::verifyFarmsteadCycle);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> SLOPE_EXCAVATION =
            TEST_FUNCTIONS.register("npc_slope_excavation", () -> ModGameTests::verifySlopeExcavation);

    private static final DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> WORLD_BOUNDARY =
            TEST_FUNCTIONS.register("world_boundary_bedrock_walls", () -> ModGameTests::verifyWorldBoundaryWalls);

    private ModGameTests() {
    }

    public static void captureCommands(RegisterCommandsEvent event) {
        registeredCommandRoot = event.getDispatcher().getRoot();
    }

    public static void register(IEventBus modEventBus) {
        TEST_FUNCTIONS.register(modEventBus);
        modEventBus.addListener(ModGameTests::registerTests);
    }

    private static void registerTests(RegisterGameTestsEvent event) {
        Holder<TestEnvironmentDefinition<?>> environment = event.registerEnvironment(
                Identifier.fromNamespaceAndPath(SmartPlayersMod.MOD_ID, "empty_world"),
                new TestEnvironmentDefinition.AllOf(List.of())
        );
        TestData<Holder<TestEnvironmentDefinition<?>>> data = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 240, 0, true
        );

        registerTest(event, "world_population", POPULATION, data);
        registerTest(event, "npc_entity_spawn", ENTITY, data);
        registerTest(event, "npc_combat_retaliation", COMBAT_RETALIATION, data);
        registerTest(event, "npc_combat_multi_threat_target_selection", COMBAT_TARGET_SELECTION, data);
        registerTest(event, "npc_ranged_combat", RANGED_COMBAT, data);
        registerTest(event, "npc_ranged_combat_flanking", RANGED_TACTICS, data);
        registerTest(event, "npc_smartbrainlib_projectile_evasion", PROJECTILE_EVASION, data);
        registerTest(event, "npc_combat_experience", COMBAT_EXPERIENCE, data);
        registerTest(event, "command_registration", COMMANDS, data);
        registerTest(event, "saved_data_round_trip", PERSISTENCE, data);
        registerTest(event, "simulation_ticks", TICK, data);

        TestData<Holder<TestEnvironmentDefinition<?>>> liveSurvivalData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 400, 0, true
        );
        registerTest(event, "npc_live_starvation_and_food_rescue", LIVE_SURVIVAL, liveSurvivalData);
        registerTest(event, "npc_combat_excludes_background_jobs", COMBAT_BACKGROUND_EXCLUSION, data);
        registerTest(event, "npc_pvp_respects_clans_and_retaliates", NPC_PVP_RELATIONS, data);
        registerTest(event, "npc_releases_empty_resource_tasks", RESOURCE_TASK_RELEASE, data);
        registerTest(event, "npc_shield_counterattack_windows", SHIELD_COUNTER_WINDOW, data);
        registerTest(event, "npc_combat_environment_flank", COMBAT_ENVIRONMENT_FLANK, data);
        registerTest(event, "npc_combat_cover_peek_sequence", COMBAT_COVER_PEEK, data);
        registerTest(event, "npc_settlement_storage_live_planner", SETTLEMENT_STORAGE_LIVE, data);

        registerTest(event, "npc_live_death_preserves_equipment_components", LIVE_DEATH_COMPONENTS, data);

        TestData<Holder<TestEnvironmentDefinition<?>>> simulationSoakData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 12_500, 0, true
        );
        registerTest(event, "npc_100_profile_survival_soak", SIMULATION_SOAK, simulationSoakData);

        TestData<Holder<TestEnvironmentDefinition<?>>> equipmentData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 400, 0, true
        );
        TestData<Holder<TestEnvironmentDefinition<?>>> furnaceData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 400, 0, true
        );
        TestData<Holder<TestEnvironmentDefinition<?>>> deathRespawnData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 1_500, 0, true
        );
        TestData<Holder<TestEnvironmentDefinition<?>>> netherBarterData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 400, 0, true
        );
        TestData<Holder<TestEnvironmentDefinition<?>>> liveTreeRouteData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 4_000, 0, true
        );
        registerTest(event, "npc_death_respawn_recovery", DEATH_RESPAWN, deathRespawnData);
        registerTest(event, "npc_ground_item_pickup", GROUND_PICKUP, data);
        registerTest(event, "npc_strategic_resource_retarget", STRATEGIC_RETARGET, data);
        TestData<Holder<TestEnvironmentDefinition<?>>> navigationObstacleData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 500, 0, true
        );
        registerTest(event, "npc_navigation_clears_natural_obstacle", NAVIGATION_OBSTACLE, navigationObstacleData);
        registerTest(event, "npc_navigation_requires_approach_progress", NAVIGATION_PROGRESS, data);
        registerTest(event, "npc_navigation_remembers_rejected_resources", NAVIGATION_REJECTION_MEMORY, data);
        registerTest(event, "npc_navigation_places_real_scaffold", NAVIGATION_SCAFFOLD, data);
        registerTest(event, "npc_navigation_reachable_waypoint", NAVIGATION_LONG_RANGE, data);
        registerTest(event, "npc_navigation_environmental_safety", NAVIGATION_SAFETY, data);
        registerTest(event, "npc_navigation_jump_and_safe_drop", NAVIGATION_VERTICAL, data);
        registerTest(event, "npc_navigation_live_goal_retarget", NAVIGATION_RETARGET, data);
        registerTest(event, "npc_live_tree_route_and_harvest", LIVE_TREE_ROUTE, liveTreeRouteData);
        registerTest(event, "npc_tree_harvest_session_safety", TREE_SESSION_SAFETY, data);
        registerTest(event, "npc_vertical_resource_search_and_house_protection", VERTICAL_RESOURCE_PROTECTION, data);
        registerTest(event, "npc_full_inventory_loot_overflow", FULL_INVENTORY_LOOT_OVERFLOW, data);
        registerTest(event, "npc_enchanting_progression", NPC_ENCHANTING, data);
        registerTest(event, "npc_enchanting_material_crafting", NPC_ENCHANTING_MATERIALS, equipmentData);
        registerTest(event, "npc_equipment_anvil_smithing", NPC_EQUIPMENT, equipmentData);
        registerTest(event, "npc_real_furnace_smelting", NPC_FURNACE, furnaceData);
        registerTest(event, "npc_vanilla_nether_portal_frame", NETHER_PORTAL, furnaceData);
        registerTest(event, "npc_nether_structure_bounds", NETHER_STRUCTURE_SCOUTING, data);
        registerTest(event, "npc_nether_piglin_barter", NETHER_PIGLIN_BARTER, netherBarterData);
        registerTest(event, "npc_nether_safe_debris_descent", NETHER_DEBRIS_DESCENT, data);
        registerTest(event, "npc_rich_itemstack_inventory", RICH_INVENTORY, data);
        registerTest(event, "npc_house_builder", HOUSE_BUILDER, data);
        registerTest(event, "npc_biome_house_architecture", BIOME_HOUSE_ARCHITECTURE, data);
        registerTest(event, "npc_live_starter_home_progression", LIVE_STARTER_HOME, data);

        TestData<Holder<TestEnvironmentDefinition<?>>> liveAutonomyData = new TestData<>(
                environment, Identifier.withDefaultNamespace("empty"), 5_500, 0, true
        );
        registerTest(event, "npc_live_autonomous_home_build", LIVE_AUTONOMY_HOME, liveAutonomyData);
        registerTest(event, "npc_home_furnishing", HOME_FURNISHING, data);
        registerTest(event, "npc_shearing_for_bedding", NPC_SHEARING, data);
        registerTest(event, "npc_bargain_auction_purchase", NPC_BARGAIN, data);
        registerTest(event, "npc_settlement_builder", SETTLEMENT_BUILDER, data);
        registerTest(event, "npc_site_clearing_protection", SITE_CLEARING, data);
        registerTest(event, "npc_farmstead_cycle", FARM_CYCLE, data);
        registerTest(event, "npc_slope_excavation", SLOPE_EXCAVATION, data);
        registerTest(event, "world_boundary_bedrock_walls", WORLD_BOUNDARY, data);
    }

    private static void registerTest(
            RegisterGameTestsEvent event,
            String name,
            DeferredHolder<Consumer<GameTestHelper>, Consumer<GameTestHelper>> function,
            TestData<Holder<TestEnvironmentDefinition<?>>> data
    ) {
        Identifier id = Identifier.fromNamespaceAndPath(SmartPlayersMod.MOD_ID, name);
        ResourceKey<Consumer<GameTestHelper>> functionKey = ResourceKey.create(
                net.minecraft.core.registries.Registries.TEST_FUNCTION, function.getId());
        event.registerTest(id, new FunctionGameTestInstance(functionKey, data));
    }

    private static void verifyWorldBoundaryWalls(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WorldBorder border = level.getWorldBorder();
        require(Math.abs(border.getCenterX()) < 0.01D && Math.abs(border.getCenterZ()) < 0.01D,
                "world border is not centered at spawn 0,0");
        require(Math.abs(border.getSize() - 2000.0D) < 0.01D,
                "players must have 1000 blocks to the border in each X/Z direction");

        int minY = level.getMinY();
        int maxY = level.getMaxY();
        int middleY = minY + (maxY - minY) / 2;
        ChunkPos west = new ChunkPos(WorldBoundaryWalls.MIN_WALL_CHUNK, 0);
        ChunkPos east = new ChunkPos(WorldBoundaryWalls.MAX_WALL_CHUNK, 0);
        ChunkPos north = new ChunkPos(0, WorldBoundaryWalls.MIN_WALL_CHUNK);
        ChunkPos south = new ChunkPos(0, WorldBoundaryWalls.MAX_WALL_CHUNK);
        ChunkPos northWest = new ChunkPos(WorldBoundaryWalls.MIN_WALL_CHUNK,
                WorldBoundaryWalls.MIN_WALL_CHUNK);
        ChunkPos northEast = new ChunkPos(WorldBoundaryWalls.MAX_WALL_CHUNK,
                WorldBoundaryWalls.MIN_WALL_CHUNK);
        ChunkPos southWest = new ChunkPos(WorldBoundaryWalls.MIN_WALL_CHUNK,
                WorldBoundaryWalls.MAX_WALL_CHUNK);
        ChunkPos southEast = new ChunkPos(WorldBoundaryWalls.MAX_WALL_CHUNK,
                WorldBoundaryWalls.MAX_WALL_CHUNK);

        // These are actual perimeter chunks. Loading them in this GameTest is deliberate;
        // production never force-loads them and only builds when players load the chunks.
        for (BlockPos boundary : List.of(
                new BlockPos(WorldBoundaryWalls.MIN_WALL_BLOCK, middleY, 0),
                new BlockPos(WorldBoundaryWalls.MAX_WALL_BLOCK, middleY, 0),
                new BlockPos(0, middleY, WorldBoundaryWalls.MIN_WALL_BLOCK),
                new BlockPos(0, middleY, WorldBoundaryWalls.MAX_WALL_BLOCK),
                new BlockPos(WorldBoundaryWalls.MIN_WALL_BLOCK, middleY, WorldBoundaryWalls.MIN_WALL_BLOCK),
                new BlockPos(WorldBoundaryWalls.MAX_WALL_BLOCK, middleY, WorldBoundaryWalls.MIN_WALL_BLOCK),
                new BlockPos(WorldBoundaryWalls.MIN_WALL_BLOCK, middleY, WorldBoundaryWalls.MAX_WALL_BLOCK),
                new BlockPos(WorldBoundaryWalls.MAX_WALL_BLOCK, middleY, WorldBoundaryWalls.MAX_WALL_BLOCK))) {
            level.getChunkAt(boundary);
        }
        for (ChunkPos edgeChunk : List.of(west, east, north, south,
                northWest, northEast, southWest, southEast)) {
            WorldBoundaryWalls.buildBoundaryChunkNowForTesting(level, edgeChunk);
        }

        // Test an old inner wall from the former 500-block radius. The natural terrain
        // next to the wall must be restored; non-natural/player-built blocks are not copied.
        ChunkPos legacyWest = new ChunkPos(-32, 0);
        level.getChunkAt(new BlockPos(-500, middleY, 0));
        BlockPos oldBedrock = new BlockPos(-500, middleY, 0);
        level.setBlock(oldBedrock, Blocks.BEDROCK.defaultBlockState(), 3);
        level.setBlock(oldBedrock.west(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(oldBedrock.east(), Blocks.AIR.defaultBlockState(), 3);
        WorldBoundaryWalls.clearLegacyInnerWalls(level, legacyWest);
        require(level.getBlockState(oldBedrock).is(Blocks.STONE),
                "legacy 500-radius bedrock wall was not replaced with adjacent natural terrain");

        BlockPos oldBedrockBesideBuild = new BlockPos(-500, middleY + 1, 0);
        level.setBlock(oldBedrockBesideBuild, Blocks.BEDROCK.defaultBlockState(), 3);
        level.setBlock(oldBedrockBesideBuild.west(), Blocks.CHEST.defaultBlockState(), 3);
        level.setBlock(oldBedrockBesideBuild.east(), Blocks.AIR.defaultBlockState(), 3);
        WorldBoundaryWalls.clearLegacyInnerWalls(level, legacyWest);
        require(level.getBlockState(oldBedrockBesideBuild).isAir(),
                "legacy wall migration copied a player-built chest into the terrain");

        int[] heights = {minY + 1, middleY, maxY - 1};
        for (int y : heights) {
            require(level.getBlockState(new BlockPos(WorldBoundaryWalls.MIN_WALL_BLOCK, y, 0))
                            .is(Blocks.BEDROCK),
                    "west wall is missing bedrock at y=" + y);
            require(level.getBlockState(new BlockPos(WorldBoundaryWalls.MAX_WALL_BLOCK, y, 0))
                            .is(Blocks.BEDROCK),
                    "east wall is missing bedrock at y=" + y);
            require(level.getBlockState(new BlockPos(0, y, WorldBoundaryWalls.MIN_WALL_BLOCK))
                            .is(Blocks.BEDROCK),
                    "north wall is missing bedrock at y=" + y);
            require(level.getBlockState(new BlockPos(0, y, WorldBoundaryWalls.MAX_WALL_BLOCK))
                            .is(Blocks.BEDROCK),
                    "south wall is missing bedrock at y=" + y);
        }

        for (int offset = 0; offset < 16; offset++) {
            require(level.getBlockState(new BlockPos(WorldBoundaryWalls.MIN_WALL_BLOCK,
                            middleY, offset)).is(Blocks.BEDROCK),
                    "west wall has a horizontal gap at z offset " + offset);
            require(level.getBlockState(new BlockPos(WorldBoundaryWalls.MAX_WALL_BLOCK,
                            middleY, offset)).is(Blocks.BEDROCK),
                    "east wall has a horizontal gap at z offset " + offset);
            require(level.getBlockState(new BlockPos(offset, middleY,
                            WorldBoundaryWalls.MIN_WALL_BLOCK)).is(Blocks.BEDROCK),
                    "north wall has a horizontal gap at x offset " + offset);
            require(level.getBlockState(new BlockPos(offset, middleY,
                            WorldBoundaryWalls.MAX_WALL_BLOCK)).is(Blocks.BEDROCK),
                    "south wall has a horizontal gap at x offset " + offset);
        }
        for (int x : new int[]{WorldBoundaryWalls.MIN_WALL_BLOCK, WorldBoundaryWalls.MAX_WALL_BLOCK}) {
            for (int z : new int[]{WorldBoundaryWalls.MIN_WALL_BLOCK, WorldBoundaryWalls.MAX_WALL_BLOCK}) {
                require(level.getBlockState(new BlockPos(x, middleY, z)).is(Blocks.BEDROCK),
                        "bedrock walls do not meet at corner " + x + "," + z);
            }
        }

        require(!level.getBlockState(new BlockPos(WorldBoundaryWalls.MIN_TRAVEL_BLOCK,
                        middleY, 0)).is(Blocks.BEDROCK),
                "west wall intrudes into the playable interior");
        require(!level.getBlockState(new BlockPos(WorldBoundaryWalls.MAX_TRAVEL_BLOCK,
                        middleY, 0)).is(Blocks.BEDROCK),
                "east wall intrudes into the playable interior");
        require(Math.abs(border.getMinX() + 1000.0D) < 0.01D
                        && Math.abs(border.getMaxX() - 1000.0D) < 0.01D
                        && Math.abs(border.getMinZ() + 1000.0D) < 0.01D
                        && Math.abs(border.getMaxZ() - 1000.0D) < 0.01D,
                "world border extents do not match +/-1000 on both axes");
        helper.succeed();
    }

    private static void verifyPopulation(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(server);
        require(data.populationCreated, "populationCreated was not set during ServerStartedEvent");
        long realPopulation = data.profiles.values().stream()
                .filter(profile -> profile != null
                        && !"true".equals(profile.structureSites.get("gametest_fixture")))
                .count();
        require(realPopulation == NpcSimulation.NPC_COUNT,
                "expected exactly " + NpcSimulation.NPC_COUNT + " world NPC profiles, got "
                        + realPopulation + " (total SavedData profiles including temporary GameTest fixtures: "
                        + data.profiles.size() + ")");
        require(data.npcClansSeeded, "initial NPC clans were not seeded");

        Set<String> names = new HashSet<>();
        Set<Integer> starterGroups = new HashSet<>();
        for (var entry : data.profiles.entrySet()) {
            NpcProfile profile = entry.getValue();
            if (profile != null && "true".equals(profile.structureSites.get("gametest_fixture"))) continue;
            require(profile != null, "null NPC profile in saved data");
            require(entry.getKey().equals(profile.uuid), "profile map key does not match NPC UUID");
            require(names.add(profile.name), "duplicate NPC name: " + profile.name);
            require(NpcProfile.isProfession(profile.profession),
                    "invalid NPC profession for " + profile.name + ": " + profile.profession);
            require(profile.x >= NpcSimulation.MIN_TRAVEL_COORD
                            && profile.x <= NpcSimulation.MAX_TRAVEL_COORD,
                    "NPC X coordinate outside world area: " + profile.x);
            require(profile.z >= NpcSimulation.MIN_TRAVEL_COORD
                            && profile.z <= NpcSimulation.MAX_TRAVEL_COORD,
                    "NPC Z coordinate outside world area: " + profile.z);
            require(profile.groupId >= -1, "invalid starter-group ID");
            if (profile.groupId >= 0) starterGroups.add(profile.groupId);
            UUID.fromString(profile.uuid);
        }
        // Starter groups are small social circles, not one 100-NPC faction.
        // Clans are tracked separately and never turn the whole server into one team.
        require(starterGroups.size() >= 4,
                "100 independent NPCs were collapsed into too few starter groups: " + starterGroups);
        long largestStarterGroup = data.profiles.values().stream()
                .filter(profile -> profile != null
                        && !"true".equals(profile.structureSites.get("gametest_fixture"))
                        && profile.groupId >= 0)
                .collect(java.util.stream.Collectors.groupingBy(
                        profile -> profile.groupId, java.util.stream.Collectors.counting()))
                .values().stream().mapToLong(Long::longValue).max().orElse(0L);
        require(largestStarterGroup <= 5L,
                "an initial social group exceeded its intended 2-5 NPC size: largest="
                        + largestStarterGroup + ", groups=" + starterGroups.size());

        long npcClanCount = data.clans.values().stream().filter(clan -> clan.npcFounded).count();
        long largestNpcClan = data.clans.values().stream().filter(clan -> clan.npcFounded)
                .mapToLong(clan -> clan.npcMembers == null ? 0L : clan.npcMembers.size())
                .max().orElse(0L);
        long totalNpcClanMembers = data.clans.values().stream().filter(clan -> clan.npcFounded)
                .mapToLong(clan -> clan.npcMembers == null ? 0L : clan.npcMembers.size()).sum();
        // NPC-founded clans start as several small communities, never as a server-wide faction.
        require(npcClanCount >= 4L,
                "initial population has too few independent NPC clans: " + npcClanCount);
        require(largestNpcClan <= 8L,
                "an initial NPC clan exceeded its intended 4-8 member size: largest="
                        + largestNpcClan + ", clans=" + npcClanCount);
        require(totalNpcClanMembers <= 64L && totalNpcClanMembers < NpcSimulation.NPC_COUNT,
                "initial clan membership absorbed almost the entire NPC population: members="
                        + totalNpcClanMembers + ", total=" + NpcSimulation.NPC_COUNT);

        WorldBorder border = server.overworld().getWorldBorder();
        require(Math.abs(border.getSize() - WorldBoundaryWalls.WORLD_SIZE) < 0.01D,
                "world border size is not 2000 blocks: " + border.getSize());
        require(Math.abs(border.getCenterX()) < 0.01D && Math.abs(border.getCenterZ()) < 0.01D,
                "world border is not centered at 0,0");

        for (var clan : data.clans.values()) {
            for (String npcId : clan.npcMembers) {
                NpcProfile member = data.profile(npcId);
                require(member != null && member.alive && clan.id.equals(member.clanId),
                        "NPC clan member index is inconsistent");
            }
        }
        helper.succeed();
    }

    private static void verifyCombatMultiThreatTargetSelection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos origin = new BlockPos(1440, 65, -1440);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        java.util.List<net.minecraft.world.entity.Entity> fixtures = new java.util.ArrayList<>();
        String profileId;

        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunkAt(new ChunkPos(cx, cz).getWorldPosition());
            }
        }
        for (int dx = -3; dx <= 14; dx++) {
            for (int dz = -3; dz <= 7; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(origin.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(origin.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "NPC could not be created for multi-threat target selection test");
        profileId = npc.getUUID().toString();
        npc.initializeProfile("ThreatPickerTest", -1);
        npc.setNoAi(true);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(npc), "server rejected multi-threat target selection NPC");
        fixtures.add(npc);

        net.minecraft.world.entity.monster.Monster nearbyIdle =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        require(nearbyIdle != null, "nearby idle hostile could not be created");
        nearbyIdle.setNoAi(true);
        nearbyIdle.setPersistenceRequired();
        nearbyIdle.snapTo(origin.getX() + 3.5D, origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(nearbyIdle), "server rejected nearby idle hostile");
        fixtures.add(nearbyIdle);

        net.minecraft.world.entity.monster.Monster busyTarget =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        require(busyTarget != null, "already-engaged hostile could not be created");
        busyTarget.setNoAi(true);
        busyTarget.setPersistenceRequired();
        busyTarget.snapTo(origin.getX() + 2.5D, origin.getY(), origin.getZ() + 3.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(busyTarget), "server rejected already-engaged hostile");
        fixtures.add(busyTarget);

        net.minecraft.world.entity.Mob victim = (net.minecraft.world.entity.Mob) BuiltInRegistries.ENTITY_TYPE
                .getValue(Identifier.parse("minecraft:cow"))
                .create(level, EntitySpawnReason.EVENT);
        require(victim != null, "victim for busy hostile could not be created");
        victim.setNoAi(true);
        victim.setPersistenceRequired();
        victim.snapTo(origin.getX() + 2.5D, origin.getY(), origin.getZ() + 5.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(victim), "server rejected busy hostile's victim");
        fixtures.add(victim);
        busyTarget.setTarget(victim);

        net.minecraft.world.entity.monster.Monster activeAttacker =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:skeleton"))
                        .create(level, EntitySpawnReason.EVENT);
        require(activeAttacker != null, "active hostile attacker could not be created");
        activeAttacker.setNoAi(true);
        activeAttacker.setPersistenceRequired();
        activeAttacker.snapTo(origin.getX() + 6.5D, origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(activeAttacker), "server rejected active hostile attacker");
        fixtures.add(activeAttacker);
        activeAttacker.setTarget(npc);

        NpcProfile profile = new NpcProfile(profileId, "ThreatPickerTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        data.profiles.put(profile.uuid, profile);
        data.changed();

        require(activeAttacker.getTarget() == npc,
                "test fixture did not establish the direct attacker relationship");
        require(busyTarget.getTarget() == victim,
                "test fixture did not establish the already-engaged hostile relationship");
        require(activeAttacker.doHurtTarget(level, npc),
                "active attacker could not deliver a real direct hit to the NPC");
        require(npc.getLastHurtByMob() == activeAttacker,
                "real hostile damage did not register the attacker on the NPC");

        // EntitySectionStorage exposes freshly added entities to radius queries on the
        // next world tick. Run the selector after that registration boundary.
        helper.runAfterDelay(1, () -> {
            try {
                java.util.List<NpcCombatTargetScorer.Candidate<net.minecraft.world.entity.LivingEntity>> candidates =
                        LiveNpcBrain.previewCombatCandidatesForTesting(level, npc, profile, data, null);
                var activeCandidate = candidates.stream()
                        .filter(candidate -> candidate.target() == activeAttacker)
                        .findFirst().orElse(null);
                require(activeCandidate != null && activeCandidate.attackingNpc(),
                        "combat scan did not classify the mob that just hit the NPC; candidates="
                                + candidates + ", attackerTarget=" + activeAttacker.getTarget()
                                + ", lastHurtBy=" + npc.getLastHurtByMob()
                                + ", mobs=" + level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                                        npc.getBoundingBox().inflate(16.0D), net.minecraft.world.entity.Mob::isAlive).size());

                net.minecraft.world.entity.LivingEntity selectedWithoutIncumbent =
                        LiveNpcBrain.previewBestCombatTargetForTesting(level, npc, profile, data, null);
                require(selectedWithoutIncumbent == activeAttacker,
                        "NPC chose a nearby idle mob instead of the farther enemy already attacking it; selected="
                                + (selectedWithoutIncumbent == null ? "none"
                                        : selectedWithoutIncumbent.getName().getString())
                                + ", candidates=" + candidates);

                npc.setTarget(nearbyIdle);
                net.minecraft.world.entity.LivingEntity selectedWithIncumbent =
                        LiveNpcBrain.previewBestCombatTargetForTesting(level, npc, profile, data, nearbyIdle);
                require(selectedWithIncumbent == activeAttacker,
                        "direct attacker did not override the NPC's low-urgency incumbent target");
                require(selectedWithIncumbent != busyTarget,
                        "NPC stole a hostile mob already fighting another entity");
                helper.succeed();
            } finally {
                for (net.minecraft.world.entity.Entity fixture : fixtures) {
                    if (fixture.isAlive()) fixture.discard();
                }
                data.profiles.remove(profile.uuid);
                data.changed();
                for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                    for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                        level.setChunkForced(cx, cz, false);
                    }
                }
            }
        });
    }

    private static void verifyCombatRetaliation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(2, 1, 2));
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "NPC entity could not be created for combat test");
        npc.initializeProfile("CombatTest", -1);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);

        net.minecraft.world.entity.monster.Monster zombie = (net.minecraft.world.entity.monster.Monster)
                BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        require(zombie != null, "zombie could not be created for combat test");
        zombie.snapTo(origin.getX() + 2.5D, origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
        level.addFreshEntity(npc);
        level.addFreshEntity(zombie);
        npc.setTarget(zombie);

        require(NpcCombatEngagement.engageUnclaimedMonster(npc, zombie),
                "NPC did not make an idle hostile mob retaliate");
        require(zombie.getTarget() == npc, "hostile mob did not target the NPC after engagement");
        // Isolate the subsequent Hoglin scenario: the first zombie is also a valid
        // vanilla Monster target and must not remain available to the second NPC's
        // ordinary NearestAttackableTargetGoal during this same GameTest.
        zombie.discard();
        npc.discard();

        // Hoglins belong in the Nether. GameTest structures are generated far outside the
        // survival border, so run this sub-scenario in a dedicated, naturally ticking Nether
        // chunk rather than letting the Overworld border kill/remove the test mob.
        ServerLevel nether = NpcDimensionPolicy.resolveLevel(
                level.getServer(), NpcDimensionPolicy.NETHER);
        require(nether != null, "Nether was not available for the Hoglin test");
        BlockPos hoglinOrigin = new BlockPos(800, 65, 800);
        int hoglinChunkX = hoglinOrigin.getX() >> 4;
        int hoglinChunkZ = hoglinOrigin.getZ() >> 4;
        nether.setChunkForced(hoglinChunkX, hoglinChunkZ, true);
        nether.getChunkAt(hoglinOrigin);
        for (int dx = -4; dx <= 8; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                nether.setBlock(hoglinOrigin.offset(dx, -1, dz),
                        Blocks.BLACKSTONE.defaultBlockState(), 3);
                for (int dy = 0; dy <= 3; dy++) {
                    nether.setBlock(hoglinOrigin.offset(dx, dy, dz),
                            Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        SmartPlayerEntity hoglinOpponent =
                ModEntities.SMART_PLAYER.get().create(nether, EntitySpawnReason.EVENT);
        require(hoglinOpponent != null, "second NPC could not be created for Hoglin combat test");
        hoglinOpponent.initializeProfile("HoglinCombatTest", -1);
        // Keep the NPC stationary so only the Hoglin's vanilla Brain is under test.
        hoglinOpponent.setNoAi(true);
        hoglinOpponent.snapTo(hoglinOrigin.getX() + 1.5D, hoglinOrigin.getY(),
                hoglinOrigin.getZ() + 0.5D, 0.0F, 0.0F);
        require(nether.addFreshEntity(hoglinOpponent), "server rejected Hoglin combat NPC");

        Hoglin hoglin = (Hoglin) BuiltInRegistries.ENTITY_TYPE
                .getValue(Identifier.parse("minecraft:hoglin"))
                .create(nether, EntitySpawnReason.EVENT);
        require(hoglin != null && hoglin instanceof net.minecraft.world.entity.monster.Enemy,
                "Hoglin must be a live vanilla Enemy implementation");
        hoglin.setPersistenceRequired();
        hoglin.snapTo(hoglinOrigin.getX() + 4.5D, hoglinOrigin.getY(),
                hoglinOrigin.getZ() + 0.5D, 180.0F, 0.0F);
        require(nether.addFreshEntity(hoglin), "server rejected hostile Hoglin entity");
        hoglin.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        require(hoglinOpponent.isAlive() && hoglin.isAlive()
                        && hoglin.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).isEmpty(),
                "Hoglin test fixture was not alive and idle before engagement");
        boolean hoglinEngaged = NpcCombatEngagement.engageUnclaimedEnemy(hoglinOpponent, hoglin);
        require(hoglinEngaged
                        && hoglin.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                            .filter(target -> target == hoglinOpponent).isPresent(),
                "NPC did not write the vanilla Hoglin Brain ATTACK_TARGET memory");
        hoglinOpponent.setTarget(hoglin);
        float hoglinHealth = hoglin.getHealth();
        require(hoglinOpponent.doHurtTarget(nether, hoglin),
                "NPC could not land a real melee hit on the selected Hoglin");
        helper.runAfterDelay(2, () -> {
            require(hoglin.getHealth() < hoglinHealth,
                    "real NPC melee attack did not damage the Hoglin");
            // GameTest callbacks can run before ServerTickEvent.Post on the same tick.
            // Invoke the exact post-tick reconciliation once at the observation boundary.
            NpcCombatEngagement.retainTrackedHoglinTargets(level.getServer());
            require(hoglin.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                            .filter(target -> target == hoglinOpponent).isPresent(),
                    "Hoglin Brain did not retain the NPC as its vanilla attack target; "
                            + "hoglinAlive=" + hoglin.isAlive() + ", mobTarget=" + hoglin.getTarget()
                            + ", npcAlive=" + hoglinOpponent.isAlive() + ", npcTarget="
                            + hoglinOpponent.getTarget() + ", brainTarget="
                            + hoglin.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null)
                            + ", npcPresent=" + (level.getEntity(hoglinOpponent.getUUID()) == hoglinOpponent));

            nether.setChunkForced(hoglinChunkX, hoglinChunkZ, false);
            SmartPlayerEntity ghastOpponent =
                    ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
            require(ghastOpponent != null, "third NPC could not be created for Ghast test");
            ghastOpponent.initializeProfile("GhastCombatTest", -1);
            ghastOpponent.snapTo(origin.getX() + 28.5D, origin.getY() + 4.0D,
                    origin.getZ() + 0.5D, 0.0F, 0.0F);
            require(level.addFreshEntity(ghastOpponent), "server rejected Ghast combat NPC");

            Ghast ghast = (Ghast) BuiltInRegistries.ENTITY_TYPE
                    .getValue(Identifier.parse("minecraft:ghast"))
                    .create(level, EntitySpawnReason.EVENT);
            require(ghast != null && ghast instanceof net.minecraft.world.entity.monster.Enemy,
                    "Ghast must implement the vanilla Enemy interface");
            ghast.setNoAi(true);
            ghast.snapTo(origin.getX() + 32.5D, origin.getY() + 4.0D,
                    origin.getZ() + 0.5D, 180.0F, 0.0F);
            require(level.addFreshEntity(ghast), "server rejected Ghast entity");
            require(NpcCombatEngagement.engageUnclaimedEnemy(ghastOpponent, ghast),
                    "NPC did not engage a flying hostile Enemy outside the Monster class");
            require(ghast.getTarget() == ghastOpponent,
                    "flying hostile Enemy did not receive the real Mob target assignment");
            helper.succeed();
        });
    }

    private static void verifySmartBrainProjectileEvasion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos origin = new BlockPos(420, 65, -420);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunkAt(new ChunkPos(cx, cz).getWorldPosition());
            }
        }
        for (int dx = -8; dx <= 22; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(origin.offset(dx, 0, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(origin.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        String npcId = UUID.randomUUID().toString();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "NPC could not be created for SmartBrainLib projectile-evasion test");
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("ProjectileEvasionTest", -1);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(npc.getBrain() instanceof net.tslat.smartbrainlib.api.internal.SmartBrain,
                "SmartPlayerEntity did not receive a SmartBrainLib brain");
        net.tslat.smartbrainlib.api.internal.SmartBrain<?> smartBrain =
                (net.tslat.smartbrainlib.api.internal.SmartBrain<?>)npc.getBrain();
        require(smartBrain.getSensors().sensorTypes().contains(
                        net.tslat.smartbrainlib.registry.SBLSensors.INCOMING_PROJECTILES.get()),
                "SmartBrainLib brain does not contain its incoming-projectile sensor");
        require(level.addFreshEntity(npc), "server rejected projectile-evasion NPC");

        net.minecraft.world.entity.monster.Monster shooter =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:skeleton"))
                        .create(level, EntitySpawnReason.EVENT);
        require(shooter != null, "skeleton shooter could not be created for projectile-evasion test");
        shooter.setNoAi(true);
        shooter.setPersistenceRequired();
        shooter.snapTo(origin.getX() + 20.5D, origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(shooter), "server rejected projectile-evasion shooter");

        Arrow arrow = new Arrow(level, shooter, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
        arrow.setPos(origin.getX() + 14.5D, origin.getY() + 1.35D, origin.getZ() + 0.5D);
        arrow.setOwner(shooter);
        arrow.setNoGravity(true);
        arrow.setDeltaMovement(-1.0D, 0.0D, 0.0D);
        require(level.addFreshEntity(arrow), "server rejected incoming test projectile");

        NpcProfile profile = new NpcProfile(npcId, "ProjectileEvasionTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.hunger = 100;
        profile.health = 20;
        data.profiles.put(profile.uuid, profile);
        data.changed();
        float startingHealth = npc.getHealth();
        helper.runAfterDelay(1, () -> pollSmartBrainProjectileEvasion(
                helper, level, npc, shooter, arrow, profile, startingHealth,
                minChunkX, maxChunkX, minChunkZ, maxChunkZ, 35));
    }

    private static void pollSmartBrainProjectileEvasion(GameTestHelper helper, ServerLevel level,
                                                        SmartPlayerEntity npc,
                                                        net.minecraft.world.entity.monster.Monster shooter,
                                                        Arrow arrow, NpcProfile profile, float startingHealth,
                                                        int minChunkX, int maxChunkX,
                                                        int minChunkZ, int maxChunkZ,
                                                        int ticksRemaining) {
        try {
            // GameTest's distant fixture chunks do not always tick custom MISC entities;
            // drive the registered SBL brain explicitly so this tests its sensor/behaviour,
            // not the test world's entity-ticking ticket implementation.
            @SuppressWarnings("unchecked")
            net.tslat.smartbrainlib.api.internal.SmartBrain<SmartPlayerEntity> smartBrain =
                    (net.tslat.smartbrainlib.api.internal.SmartBrain<SmartPlayerEntity>)npc.getBrain();
            for (Object sensor : smartBrain.getSensors()) {
                ((net.tslat.smartbrainlib.api.core.sensor.ExtendedSensor)sensor).tick(level, npc);
            }
            dev.shuterok.smartplayers.ai.NpcProjectileEvasionBehaviour.runReflex(npc);

            if (profile.lastAction != null && profile.lastAction.startsWith("dodging incoming projectile")) {
                BlockPos dodge = npc.getPathfindingGoal();
                require(dodge != null, "SBL detected the projectile but the NPC did not choose an evasive route");
                require(Math.abs(dodge.getZ() - npc.blockPosition().getZ()) >= 1,
                        "NPC chose a route that did not move laterally away from the arrow line: " + dodge);
                helper.runAfterDelay(16, () -> {
                    try {
                        require(npc.getHealth() >= startingHealth,
                                "NPC took damage despite the projectile-evasion route: "
                                        + npc.getHealth() + "/" + startingHealth);
                        boolean reachedDodgePoint = npc.distanceToSqr(
                                dodge.getX() + 0.5D, dodge.getY(), dodge.getZ() + 0.5D) <= 6.25D;
                        double lateralDisplacement = Math.abs(npc.getZ() - (profile.z + 0.5D));
                        boolean madeLateralProgress = lateralDisplacement >= 0.75D
                                && dodge.equals(npc.getPathfindingGoal());
                        boolean stillFollowingDodge = dodge.equals(npc.getPathfindingGoal())
                                && npc.getNavigation().getPath() != null
                                && !npc.getNavigation().isDone();
                        require(reachedDodgePoint || madeLateralProgress || stillFollowingDodge,
                                "NPC abandoned its evasive route before reaching safety: action="
                                        + profile.lastAction + ", position=" + npc.position()
                                        + ", lateralDisplacement=" + lateralDisplacement
                                        + ", dodge=" + dodge + ", pathGoal=" + npc.getPathfindingGoal());
                        npc.discard();
                        shooter.discard();
                        if (arrow.isAlive()) arrow.discard();
                        SmartPlayersSavedData.get(level.getServer()).profiles.remove(profile.uuid);
                        SmartPlayersSavedData.get(level.getServer()).changed();
                        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                                level.setChunkForced(cx, cz, false);
                            }
                        }
                        helper.succeed();
                    } catch (RuntimeException exception) {
                        npc.discard();
                        shooter.discard();
                        if (arrow.isAlive()) arrow.discard();
                        SmartPlayersSavedData.get(level.getServer()).profiles.remove(profile.uuid);
                        SmartPlayersSavedData.get(level.getServer()).changed();
                        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                                level.setChunkForced(cx, cz, false);
                            }
                        }
                        throw exception;
                    }
                });
                return;
            }
            if (ticksRemaining <= 0) {
                throw new IllegalStateException("SmartBrainLib did not trigger projectile evasion; action="
                        + profile.lastAction + ", pathGoal=" + npc.getPathfindingGoal()
                        + ", brain=" + npc.getBrain().getClass().getName()
                        + ", incomingMemory=" + npc.getBrain().getMemory(
                                net.tslat.smartbrainlib.registry.SBLMemoryTypes.INCOMING_PROJECTILES.get()).isPresent()
                        + ", arrowAlive=" + arrow.isAlive());
            }
            helper.runAfterDelay(1, () -> pollSmartBrainProjectileEvasion(
                    helper, level, npc, shooter, arrow, profile, startingHealth,
                    minChunkX, maxChunkX, minChunkZ, maxChunkZ, ticksRemaining - 1));
        } catch (RuntimeException exception) {
            npc.discard();
            shooter.discard();
            if (arrow.isAlive()) arrow.discard();
            SmartPlayersSavedData.get(level.getServer()).profiles.remove(profile.uuid);
            SmartPlayersSavedData.get(level.getServer()).changed();
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    level.setChunkForced(cx, cz, false);
                }
            }
            throw exception;
        }
    }

    private static void verifyCombatExperience(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(2, 1, 2));
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "NPC could not be created for combat experience test");
        npc.initializeProfile("CombatExperienceTest", -1);
        npc.setNoAi(true);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(npc), "server rejected combat XP NPC");

        // This profile deliberately remains local to the test. The GameTest server
        // runs the 100-NPC population checks against shared SavedData concurrently.
        NpcProfile profile = new NpcProfile(npc.getUUID().toString(), "CombatExperienceTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        long expectedExperience = 0L;
        for (int index = 0; index < 2; index++) {
                net.minecraft.world.entity.monster.Monster zombie =
                        (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                                .getValue(Identifier.parse("minecraft:zombie"))
                                .create(level, EntitySpawnReason.EVENT);
                require(zombie != null, "zombie could not be created for combat XP test");
                zombie.setNoAi(true);
                zombie.setHealth(1.0F);
                zombie.snapTo(origin.getX() + 2.5D + index * 2.0D,
                        origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
                require(level.addFreshEntity(zombie), "server rejected combat XP target");

                int reward = zombie.getExperienceReward(level, npc);
                require(reward > 0, "vanilla zombie returned no XP for a real NPC kill");
                expectedExperience += reward;
                require(npc.doHurtTarget(level, zombie), "NPC failed to land the lethal melee hit");
                require(!zombie.isAlive(), "zombie survived the lethal combat XP test hit");
                require(CommonEvents.awardMobKillExperience(level, npc, zombie, profile) == reward,
                        "NPC profile did not receive the exact vanilla XP reward for the mob kill");
            }

        require(profile.experiencePoints == expectedExperience,
                "NPC did not receive the vanilla mob XP rewards: expected="
                        + expectedExperience + ", actual=" + profile.experiencePoints);
        require(dev.shuterok.smartplayers.sim.NpcExperienceProgression.level(profile) >= 1,
                "accumulated mob kill XP did not advance the NPC to level one");
        npc.discard();
        helper.succeed();
    }

    private static void verifyRangedCombatFlanking(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Keep this larger pathfinding arena far from the ranged-projectile fixture
        // at (700,700), so concurrent GameTests never force/unforce the same chunks.
        BlockPos origin = new BlockPos(-700, 65, -700);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        for (int x = origin.getX() - 15; x <= origin.getX() + 15; x++) {
            for (int z = origin.getZ() - 15; z <= origin.getZ() + 15; z++) {
                level.setBlock(new BlockPos(x, origin.getY() - 1, z), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, origin.getY(), z), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, origin.getY() + 1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "NPC could not be created for ranged flanking test");
        String npcId = UUID.randomUUID().toString();
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("FlankingArcherTest", -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);
        require(level.addFreshEntity(npc), "server rejected ranged flanking NPC");

        net.minecraft.world.entity.monster.Monster target =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        require(target != null && target instanceof net.minecraft.world.entity.monster.Enemy,
                "hostile target could not be created for ranged flanking test");
        target.setNoAi(true);
        target.snapTo(origin.getX() + 6.5D, origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(target), "server rejected ranged flanking target");
        npc.setTarget(target);

        NpcProfile profile = new NpcProfile(npcId, "FlankingArcherTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.health = 20;
        require(profile.addStack(new ItemStack(Items.BOW), level.registryAccess()) == 1,
                "ranged flanking NPC could not store its real bow");
        profile.addItem("minecraft:arrow", 8);
        require(NpcRangedCombat.hasUsableBow(level, profile),
                "ranged flanking NPC does not expose a valid personal bow and arrow loadout");

        require(npc.hasLineOfSight(target), "ranged flanking fixture has no clear line of sight");
        BlockPos candidate = NpcCombatTactics.previewRangedPosition(level, npc, profile, target);
        require(candidate != null && level.hasChunkAt(candidate)
                        && level.getWorldBorder().isWithinBounds(candidate),
                "personal ranged tactic did not select a loaded in-bounds flank position: " + candidate);
        double candidateRange = Math.sqrt(candidate.distToCenterSqr(
                target.getX(), target.getY(), target.getZ()));
        require(candidateRange >= 6.0D && candidateRange <= 17.0D,
                "archer selected an unsafe or excessive firing distance: " + candidateRange
                        + ", candidate=" + candidate);

        helper.runAfterDelay(1, () -> pollRangedCombatFlanking(
                helper, level, npc, target, profile, candidate, minChunkX, maxChunkX,
                minChunkZ, maxChunkZ, 80));
    }

    private static void pollRangedCombatFlanking(GameTestHelper helper, ServerLevel level,
                                                 SmartPlayerEntity npc,
                                                 net.minecraft.world.entity.LivingEntity target,
                                                 NpcProfile profile, BlockPos candidate,
                                                 int minChunkX, int maxChunkX,
                                                 int minChunkZ, int maxChunkZ,
                                                 int ticksRemaining) {
        try {
            boolean repositioning = NpcCombatTactics.maintainRangedSpacing(
                    level, npc, profile, target, level.getGameTime());
            if (repositioning && candidate.equals(npc.getPathfindingGoal())) {
                require(profile.lastAction.contains("flanking"),
                        "NPC did not record its tactical reposition action: " + profile.lastAction);
                require(NpcCombatTactics.maintainRangedSpacing(
                                level, npc, profile, target, level.getGameTime() + 10L),
                        "NPC abandoned its active flank before the reposition interval elapsed");
                require(candidate.equals(npc.getPathfindingGoal()),
                        "NPC changed its flank every brain tick instead of respecting the tactical cooldown");
                npc.getNavigation().stop();
                npc.snapTo(candidate.getX() + 0.5D, candidate.getY(), candidate.getZ() + 0.5D,
                        npc.getYRot(), npc.getXRot());
                require(npc.hasLineOfSight(target),
                        "NPC reached its selected flank but still had no firing line to the opponent");
                require(NpcRangedCombat.tryFire(level, npc, profile, target, level.getGameTime() + 1_000L),
                        "NPC reached the flank but failed to launch a real bow projectile");
                require(profile.countItem("minecraft:arrow") == 7
                                && profile.lastAction.contains("fired a real bow"),
                        "flank shot did not consume ammunition and record a real attack");
                npc.discard();
                target.discard();
                for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                    for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                        level.setChunkForced(cx, cz, false);
                    }
                }
                helper.succeed();
                return;
            }
            if (ticksRemaining <= 0) {
                throw new IllegalStateException("NPC did not start its reachable ranged flank route; "
                        + "candidate=" + candidate + ", pathGoal=" + npc.getPathfindingGoal()
                        + ", action=" + profile.lastAction + ", hasLineOfSight=" + npc.hasLineOfSight(target));
            }
            helper.runAfterDelay(1, () -> pollRangedCombatFlanking(
                    helper, level, npc, target, profile, candidate, minChunkX, maxChunkX,
                    minChunkZ, maxChunkZ, ticksRemaining - 1));
        } catch (RuntimeException exception) {
            npc.getNavigation().stop();
            npc.discard();
            target.discard();
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    level.setChunkForced(cx, cz, false);
                }
            }
            throw exception;
        }
    }

    private static void verifyRangedCombat(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // GameTest markers are far outside the 2000 x 2000 survival map. Use a dedicated
        // in-bounds arena so the actual server-owned projectile is not rejected by the border.
        BlockPos origin = new BlockPos(700, 65, 700);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        level.getChunkAt(origin);
        for (int dx = -2; dx <= 9; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 3);
                for (int dy = 0; dy <= 3; dy++) {
                    level.setBlock(origin.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "NPC entity could not be created for ranged combat test");
        npc.initializeProfile("RangedCombatTest", -1);
        npc.setNoAi(true);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        for (net.minecraft.world.entity.Mob ambient :
                level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                        npc.getBoundingBox().inflate(48.0D),
                        candidate -> candidate instanceof net.minecraft.world.entity.monster.Enemy)) {
            ambient.discard();
        }
        require(level.addFreshEntity(npc), "server rejected ranged-combat NPC");

        net.minecraft.world.entity.monster.Monster zombie =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        require(zombie != null, "zombie could not be created for ranged combat test");
        zombie.snapTo(origin.getX() + 5.5D, origin.getY(), origin.getZ() + 0.5D, 180.0F, 0.0F);
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        require(level.addFreshEntity(zombie), "server rejected ranged-combat target");

        NpcProfile profile = new NpcProfile(npc.getUUID().toString(), "RangedCombatTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        require(profile.addStack(new ItemStack(Items.BOW), level.registryAccess()) == 1,
                "NPC inventory rejected a real bow ItemStack");
        profile.addItem("minecraft:arrow", 3);
        float zombieHealth = zombie.getHealth();

        require(NpcRangedCombat.tryFire(level, npc, profile, zombie, level.getGameTime()),
                "NPC did not fire a real arrow at a reachable hostile target");
        require(profile.countItem("minecraft:arrow") == 2,
                "ranged attack did not consume exactly one arrow");
        require(profile.richInventory.stream().anyMatch(stack -> "minecraft:bow".equals(stack.itemId)
                        && stack.toItemStack(level.registryAccess()).getDamageValue() == 1),
                "ranged attack did not persist actual bow durability");

        // addFreshEntity is accepted synchronously, while entity-manager visibility is
        // deferred. Verify the complete projectile path through its actual hit on the target
        // instead of reading the same-tick entity index (which is not a stable observation API).
        helper.runAfterDelay(24, () -> {
            try {
                require(zombie.getHealth() < zombieHealth,
                        "real server-owned Arrow did not damage the hostile target: health="
                                + zombie.getHealth() + "/" + zombieHealth
                                + ", targetAlive=" + zombie.isAlive()
                                + ", targetBounds=" + zombie.getBoundingBox()
                                + ", nearbyArrows=" + level.getEntitiesOfClass(Arrow.class,
                                    zombie.getBoundingBox().inflate(4.0D),
                                    arrow -> arrow.getOwner() == npc).size());
                helper.succeed();
            } finally {
                for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                    if (entity instanceof Arrow arrow && arrow.getOwner() == npc) arrow.discard();
                }
                zombie.discard();
                npc.discard();
                for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                    for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                        level.setChunkForced(cx, cz, false);
                    }
                }
            }
        });
    }

    private static void verifyEntitySpawn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "registered SmartPlayer entity type could not create an entity");

        npc.initializeProfile("GameTest NPC", -1);
        require(npc.getMaxHealth() > 0.0F, "NPC max-health attribute is missing");
        var pos = helper.absolutePos(net.minecraft.core.BlockPos.ZERO).above();
        npc.snapTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(npc), "server rejected a new SmartPlayer entity");
        require(level.getEntity(npc.getUUID()) == npc, "spawned NPC is not present in the server level");
        npc.discard();
        helper.succeed();
    }



    /**
     * Exercises the real live brain at the exact transition that used to strand an NPC:
     * it has walked toward a log, then crafts the wooden pickaxe and must immediately
     * replace that obsolete log target with stone for its committed iron-armor plan.
     */
    private static void verifyStrategicResourceRetarget(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        // GameTest structures are placed millions of blocks away to isolate fixtures,
        // beyond this mod's intentionally bounded 2000x2000 world. Run the actual NPC
        // scenario in a deliberately loaded spawn-region chunk inside the playable map.
        int floorY = Math.max(level.getMinY() + 2, Math.min(level.getMaxY() - 10, 200));
        BlockPos origin = new BlockPos(500, floorY, 500);
        level.getChunkAt(origin);

        UUID uuid = UUID.randomUUID();

        for (int dx = -2; dx <= 10; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                level.setBlock(origin.offset(dx, 0, dz), Blocks.DIRT.defaultBlockState(), 3);
            }
        }
        // Keep the obsolete tree to the side; the stone work site is nearby and clear.
        BlockPos oldTreeTarget = origin.offset(0, 1, 2);
        BlockPos stoneTarget = origin.offset(1, 1, 0);
        level.setBlock(oldTreeTarget, Blocks.OAK_LOG.defaultBlockState(), 3);
        level.setBlock(stoneTarget, Blocks.STONE.defaultBlockState(), 3);

        NpcProfile profile = new NpcProfile(uuid.toString(), "Strategic Retarget Test", -1,
                origin.getX(), floorY + 1, origin.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "miner";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeTier = 1;
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.hunger = 100;
        profile.addItem("minecraft:oak_log", 2);
        data.profiles.put(profile.uuid, profile);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create strategic-retarget NPC");
        npc.setUUID(uuid);
        npc.initializeProfile(profile.name, profile.groupId);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.snapTo(origin.getX() + 0.5D, floorY + 1.0D, origin.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setTargetLog(oldTreeTarget);
        // Model the stale scan cooldown that was left behind while the NPC approached the tree.
        npc.setNextResourceSearch(level.getGameTime() + 100L);

        require(level.addFreshEntity(npc), "server rejected strategic-retarget NPC");

        // Let the real entity receive an ordinary server tick first. This establishes
        // on-ground/navigation state just as it exists in a player's running world.
        helper.runAfterDelay(1, () -> {
            try {
                LiveNpcBrain.tick(npc);

                require(NpcStrategicPlanner.hasIronArmorGoal(profile),
                        "test NPC did not activate its persistent iron-armor goal");
                require("minecraft:wooden_pickaxe".equals(profile.equippedTool),
                        "strategic crafting refused to spend the two logs reserved for a future house upgrade; tool="
                                + profile.equippedTool + ", action=" + profile.lastAction);
                require(stoneTarget.equals(npc.getTargetLog()),
                        "NPC discarded the obsolete tree target but did not immediately select nearby stone; target="
                                + npc.getTargetLog() + ", searchAt=" + npc.getNextResourceSearch()
                                + ", now=" + level.getGameTime() + ", action=" + profile.lastAction
                                + ", goal=" + profile.strategicGoal + ", task=" + profile.activeTask
                                + ", inventory=" + profile.inventory);
                require(level.getBlockState(oldTreeTarget).is(Blocks.OAK_LOG),
                        "NPC harvested the obsolete tree instead of following the next dependency");
                require(npc.getChoppingTicks() > 0,
                        "NPC selected the stone but did not begin its real mining work");

                // Repeatedly tick the live brain against the same target. Chopping progress
                // must survive target refreshes, and stone must enter the inventory as cobble.
                for (int tick = 0; tick < 8 && level.getBlockState(stoneTarget).is(Blocks.STONE); tick++) {
                    LiveNpcBrain.tick(npc);
                }
                require(level.getBlockState(stoneTarget).isAir(),
                        "NPC reached the stone target but did not finish its mining action; action="
                                + profile.lastAction + ", chopTicks=" + npc.getChoppingTicks());
                require(profile.countItem("minecraft:cobblestone") == 1,
                        "mined stone did not produce the cobblestone needed by the next pickaxe; inventory="
                                + profile.inventory + ", items=" + profile.itemIds());
                require(npc.getTargetLog() == null
                                && npc.getNextResourceSearch() <= level.getGameTime() + 1L,
                        "completed mining left the NPC on the old long resource-search cooldown");
            } finally {
                npc.discard();
                data.profiles.remove(profile.uuid);
                data.changed();
            }
            helper.succeed();
        });
    }

    private static void verifyNavigationProgressRequiresApproach(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(2, 1, 2);
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create navigation-progress NPC");
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        BlockPos waypoint = origin.offset(10, 0, 0);
        BlockPos finalGoal = origin.offset(80, 0, 0);
        npc.setPathfindingGoal(finalGoal);
        npc.setNavigationWatchTarget(waypoint);
        require(finalGoal.equals(npc.getPathfindingGoal())
                        && waypoint.equals(npc.getNavigationWatchTarget()),
                "segment watchdog target overwrote the NPC's final objective");

        require(!npc.isNavigationStuck(waypoint, 0L),
                "fresh navigation target was immediately considered stuck");
        npc.snapTo(origin.getX() + 1.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(!npc.isNavigationStuck(waypoint, 10L),
                "genuine movement toward the waypoint was not counted as progress");

        // Deliberately oscillate between two positions. This is movement, but it does
        // not reduce the best distance to the waypoint and must not reset the watchdog.
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(!npc.isNavigationStuck(waypoint, 20L),
                "navigation should get a recovery window before the timeout");
        npc.snapTo(origin.getX() + 1.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(!npc.isNavigationStuck(waypoint, 30L),
                "oscillation should not trigger before the no-progress timeout");
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        require(npc.isNavigationStuck(waypoint, 70L),
                "NPC moving back and forth without approaching its waypoint was not detected as stuck");

        npc.discard();
        helper.succeed();
    }

    private static void verifyRejectedTargetMemory(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(2, 1, 2);
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create target-rejection NPC");
        long now = level.getGameTime();
        BlockPos firstTree = origin.offset(2, 0, 0);
        BlockPos secondTree = origin.offset(8, 0, 0);

        npc.rejectTargetLog(firstTree, now + 200L);
        require(npc.isRejectedTargetLog(firstTree, now),
                "first unreachable tree was not recorded");
        npc.rejectTargetLog(secondTree, now + 200L);
        require(npc.isRejectedTargetLog(firstTree, now),
                "rejecting a second tree erased the first rejection");
        require(npc.isRejectedTargetLog(secondTree, now),
                "second unreachable tree was not recorded");
        require(!npc.isRejectedTargetLog(firstTree, now + 201L)
                        && !npc.isRejectedTargetLog(secondTree, now + 201L),
                "expired resource rejections were not cleared");

        npc.discard();
        helper.succeed();
    }

    private static void verifyNavigationClearsNaturalObstacle(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        // Use an already-loaded point inside the normal world border. GameTests in this
        // environment execute concurrently; never move the shared WorldBorder for a fixture.
        BlockPos origin = new BlockPos(350, 64, 350);
        level.getChunkAt(origin);
        int floorY = origin.getY();

        // Compact 2-block-high corridor kept within one loaded chunk. Side walls and roof
        // are tracked as player construction; only the natural leaves may be cleared.
        for (int x = 0; x <= 5; x++) {
            for (int z = -1; z <= 1; z++) {
                level.setBlock(origin.offset(x, 0, z), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        for (int x = 0; x <= 5; x++) {
            for (int y = 1; y <= 2; y++) {
                for (int z : new int[]{-1, 1}) {
                    BlockPos wall = origin.offset(x, y, z);
                    level.setBlock(wall, Blocks.STONE.defaultBlockState(), 3);
                    data.trackPlacedRewardBlock(level.dimension().identifier().toString(), wall);
                }
            }
        }
        for (int x = 0; x <= 5; x++) {
            for (int z = -1; z <= 1; z++) {
                BlockPos roof = origin.offset(x, 3, z);
                level.setBlock(roof, Blocks.STONE.defaultBlockState(), 3);
                data.trackPlacedRewardBlock(level.dimension().identifier().toString(), roof);
            }
        }
        for (int z = -1; z <= 1; z++) {
            for (int y = 1; y <= 2; y++) {
                for (int x : new int[]{0, 5}) {
                    BlockPos endWall = origin.offset(x, y, z);
                    level.setBlock(endWall, Blocks.STONE.defaultBlockState(), 3);
                    data.trackPlacedRewardBlock(level.dimension().identifier().toString(), endWall);
                }
            }
        }

        BlockPos npcFloor = origin.offset(1, 0, 0);
        BlockPos lowerLeaves = origin.offset(2, 1, 0);
        BlockPos upperLeaves = origin.offset(2, 2, 0);
        // The last standing cell beside the tree is blocked too. A valid route must
        // be allowed to clear foliage at its final approach, not only in mid-corridor.
        BlockPos approachLowerLeaves = origin.offset(3, 1, 0);
        BlockPos approachUpperLeaves = origin.offset(3, 2, 0);
        BlockPos log = origin.offset(4, 1, 0);
        level.setBlock(lowerLeaves, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        level.setBlock(upperLeaves, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        level.setBlock(approachLowerLeaves, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        level.setBlock(approachUpperLeaves, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        level.setBlock(log, Blocks.OAK_LOG.defaultBlockState(), 3);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create navigation-test NPC");
        NpcProfile profile = new NpcProfile("00000000-0000-0000-0000-000000000781",
                "Route Test", -1, npcFloor.getX(), floorY + 1, npcFloor.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "lumberjack";
        profile.equippedTool = "minecraft:iron_axe";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        data.profiles.put(profile.uuid, profile);
        npc.setUUID(UUID.fromString(profile.uuid));
        npc.initializeProfile("Route Test", -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        npc.snapTo(npcFloor.getX() + 0.5D, floorY + 1.0D, npcFloor.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(npc), "server rejected navigation-test NPC");

        NpcPathfindingEngine.RouteStep first =
                NpcPathfindingEngine.previewNextStep(level, npc, profile, log);
        require(NpcPathfindingEngine.canBreakForNavigation(level, lowerLeaves)
                        && NpcPathfindingEngine.canBreakForNavigation(level, upperLeaves)
                        && NpcPathfindingEngine.canBreakForNavigation(level, approachLowerLeaves)
                        && NpcPathfindingEngine.canBreakForNavigation(level, approachUpperLeaves),
                "natural leaf fixture was not eligible for safe route clearing; corridor="
                        + level.getBlockState(lowerLeaves) + "/" + level.getBlockState(upperLeaves)
                        + ", approach=" + level.getBlockState(approachLowerLeaves)
                        + "/" + level.getBlockState(approachUpperLeaves));
        require(first != null && first.action() == NpcPathfindingEngine.Action.BREAK,
                "A* did not plan to clear the natural leaf obstruction; step=" + first
                        + ", npc=" + npc.blockPosition() + ", target=" + log
                        + ", startFloor=" + level.getBlockState(npcFloor)
                        + ", targetFloor=" + level.getBlockState(log.below())
                        + ", startChunkLoaded=" + level.hasChunkAt(npc.blockPosition())
                        + ", targetChunkLoaded=" + level.hasChunkAt(log)
                        + ", targetAdjacentStandable=" + level.getBlockState(log.west())
                        + ", wall=" + level.getBlockState(origin.offset(2, 1, 1)));

        helper.runAfterDelay(1, () -> pollNavigationCorridor(
                helper, level, data, npc, profile, log, lowerLeaves, upperLeaves,
                approachLowerLeaves, approachUpperLeaves, origin, 180));
    }

    /**
     * Executes one real navigation work slice per world tick. The old synchronous
     * loop could spend all its calls in the shared per-tick A* budget and never
     * advance the multi-tick leaf-breaking action.
     */
    private static void pollNavigationCorridor(GameTestHelper helper, ServerLevel level,
                                               SmartPlayersSavedData data, SmartPlayerEntity npc,
                                               NpcProfile profile, BlockPos log,
                                               BlockPos lowerLeaves, BlockPos upperLeaves,
                                               BlockPos approachLowerLeaves, BlockPos approachUpperLeaves,
                                               BlockPos origin, int ticksRemaining) {
        if (level.getBlockState(lowerLeaves).isAir() && level.getBlockState(upperLeaves).isAir()) {
            npc.getNavigation().stop();
            npc.snapTo(origin.getX() + 2.5D, origin.getY() + 1.0D,
                    origin.getZ() + 0.5D, 0.0F, 0.0F);
            NpcPathfindingEngine.RouteStep finalApproach =
                    NpcPathfindingEngine.previewNextStep(level, npc, profile, log);
            require(finalApproach != null && finalApproach.action() == NpcPathfindingEngine.Action.BREAK
                            && (approachLowerLeaves.equals(finalApproach.blockTarget())
                            || approachUpperLeaves.equals(finalApproach.blockTarget())),
                    "A* could not plan to clear foliage at the final tree approach; step=" + finalApproach
                            + ", lower=" + level.getBlockState(approachLowerLeaves)
                            + ", upper=" + level.getBlockState(approachUpperLeaves));
            helper.runAfterDelay(1, () -> pollNavigationFinalApproach(
                    helper, level, data, npc, profile, log, approachLowerLeaves,
                    approachUpperLeaves, origin, ticksRemaining));
            return;
        }

        if (ticksRemaining <= 0) {
            throw new IllegalStateException("NPC route recovery timed out while clearing corridor leaves; lower="
                    + level.getBlockState(lowerLeaves) + ", upper=" + level.getBlockState(upperLeaves)
                    + ", lastAction=" + profile.lastAction);
        }
        NpcPathfindingEngine.navigateToBlock(level, npc, profile, log, 1.0D);
        helper.runAfterDelay(1, () -> pollNavigationCorridor(
                helper, level, data, npc, profile, log, lowerLeaves, upperLeaves,
                approachLowerLeaves, approachUpperLeaves, origin, ticksRemaining - 1));
    }

    private static void pollNavigationFinalApproach(GameTestHelper helper, ServerLevel level,
                                                    SmartPlayersSavedData data, SmartPlayerEntity npc,
                                                    NpcProfile profile, BlockPos log,
                                                    BlockPos approachLowerLeaves, BlockPos approachUpperLeaves,
                                                    BlockPos origin, int ticksRemaining) {
        if (level.getBlockState(approachLowerLeaves).isAir()
                && level.getBlockState(approachUpperLeaves).isAir()) {
            require(level.getBlockState(log).is(Blocks.OAK_LOG),
                    "route recovery destroyed the actual resource target");
            require(level.getBlockState(origin.offset(2, 1, 1)).is(Blocks.STONE),
                    "route recovery damaged a tracked player-built corridor wall");
            npc.discard();
            data.profiles.remove(profile.uuid);
            data.changed();
            helper.succeed();
            return;
        }
        if (ticksRemaining <= 0) {
            throw new IllegalStateException("NPC route recovery timed out at the final tree approach; lower="
                    + level.getBlockState(approachLowerLeaves) + ", upper="
                    + level.getBlockState(approachUpperLeaves) + ", lastAction=" + profile.lastAction);
        }
        NpcPathfindingEngine.navigateToBlock(level, npc, profile, log, 1.0D);
        helper.runAfterDelay(1, () -> pollNavigationFinalApproach(
                helper, level, data, npc, profile, log, approachLowerLeaves,
                approachUpperLeaves, origin, ticksRemaining - 1));
    }

    private static void verifyLongRangeWaypointSelection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();

        // Keep the entire fixture and all candidate waypoints inside one already-loaded
        // chunk. The final destination is deliberately far away and must remain unloaded.
        BlockPos origin = new BlockPos(593, 65, 593);
        level.getChunkAt(origin);
        for (int x = 593; x <= 607; x++) {
            for (int z = 593; z <= 597; z++) {
                level.setBlock(new BlockPos(x, 64, z), Blocks.BEDROCK.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, 65, z), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, 66, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create long-range navigation NPC");
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);
        require(level.addFreshEntity(npc), "server rejected long-range navigation NPC");

        BlockPos distantGoal = origin.offset(320, 0, 0);
        require(!level.hasChunkAt(distantGoal),
                "long-range test destination unexpectedly started in a loaded chunk");

        BlockPos waypoint = NpcPathfindingEngine.previewForwardWaypointForTesting(
                level, npc, distantGoal);
        StringBuilder candidateDiagnostics = new StringBuilder();
        for (int dx : new int[]{8, 14}) {
            BlockPos candidate = origin.offset(dx, 0, 0);
            var candidatePath = npc.getNavigation().createPath(candidate, 0);
            candidateDiagnostics.append(" candidate=").append(candidate)
                    .append(" loaded=").append(level.hasChunkAt(candidate))
                    .append(" feet=").append(level.getBlockState(candidate))
                    .append(" floor=").append(level.getBlockState(candidate.below()))
                    .append(" border=").append(level.getWorldBorder().isWithinBounds(candidate))
                    .append(" path=").append(candidatePath == null ? "null"
                            : "nodes=" + candidatePath.getNodeCount() + ",reachable=" + candidatePath.canReach());
        }
        require(waypoint != null,
                "planner did not find a reachable intermediate waypoint in loaded terrain;"
                        + candidateDiagnostics + " "
                        + NpcPathfindingEngine.diagnoseForwardWaypointsForTesting(
                                level, npc, distantGoal));
        NpcProfile profile = new NpcProfile("00000000-0000-0000-0000-000000000783",
                "Waypoint Test", -1, origin.getX(), origin.getY(), origin.getZ());
        NpcPathfindingEngine.RouteStep firstLocalStep =
                NpcPathfindingEngine.previewPositionStepForTesting(level, npc, profile, waypoint);
        require(firstLocalStep != null,
                "local A* could not start a route to the selected waypoint; waypoint=" + waypoint
                        + ", diagnostics=" + NpcPathfindingEngine.diagnoseForwardWaypointsForTesting(
                                level, npc, distantGoal));
        require(level.hasChunkAt(waypoint),
                "planner selected a waypoint in an unloaded chunk");
        require(Math.sqrt(waypoint.distSqr(origin)) < Math.sqrt(distantGoal.distSqr(origin)),
                "intermediate waypoint did not move toward the final destination");
        require(!level.hasChunkAt(distantGoal),
                "waypoint planning force-loaded the final destination chunk");

        NpcPathfindingEngine.NavigationResult liveRoute =
                NpcPathfindingEngine.navigateToPosition(level, npc, profile, distantGoal, 1.0D);
        require(liveRoute != NpcPathfindingEngine.NavigationResult.BLOCKED,
                "live long-range navigation rejected the unloaded final goal: " + liveRoute
                        + ", action=" + profile.lastAction);
        require(distantGoal.equals(npc.getPathfindingGoal()),
                "long-range navigation replaced the final goal with a temporary waypoint");
        if (liveRoute == NpcPathfindingEngine.NavigationResult.MOVING) {
            BlockPos liveWaypoint = npc.getNavigationWatchTarget();
            require(liveWaypoint != null && !liveWaypoint.equals(distantGoal)
                            && level.hasChunkAt(liveWaypoint),
                    "live long-range navigation did not execute a loaded intermediate segment: "
                            + liveWaypoint);
        }
        require(!level.hasChunkAt(distantGoal),
                "live long-range navigation force-loaded the final destination chunk");

        npc.discard();
        helper.succeed();
    }

    private static void verifyNavigationEnvironmentalSafety(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(2, 1, 2);
        int[] forcedChunks = forceGameTestArea(level, origin.offset(5, 0, 0));

        // A straight route is blocked by multiple environmental hazards.
        // The NPC must take the available side corridor, not accept replaceable hazard blocks.
        for (int x = -1; x <= 11; x++) {
            for (int z = -3; z <= 3; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(origin.offset(x, 0, z), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(origin.offset(x, 1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        level.setBlock(origin.offset(1, 0, 0), Blocks.FIRE.defaultBlockState(), 3);
        level.setBlock(origin.offset(2, 0, 0), Blocks.SOUL_FIRE.defaultBlockState(), 3);
        level.setBlock(origin.offset(3, 0, 0), Blocks.WITHER_ROSE.defaultBlockState(), 3);
        level.setBlock(origin.offset(4, 0, 0), Blocks.SWEET_BERRY_BUSH.defaultBlockState(), 3);
        level.setBlock(origin.offset(5, 0, 0), Blocks.POWDER_SNOW.defaultBlockState(), 3);
        level.setBlock(origin.offset(6, -1, 0), Blocks.MAGMA_BLOCK.defaultBlockState(), 3);
        level.setBlock(origin.offset(7, 0, 0), Blocks.CAMPFIRE.defaultBlockState(), 3);
        level.setBlock(origin.offset(8, 0, 0), Blocks.CACTUS.defaultBlockState(), 3);
        for (int x = 1; x <= 4; x++) {
            level.setBlock(origin.offset(x, 0, 1), Blocks.WATER.defaultBlockState(), 3);
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) {
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("could not create environmental-navigation NPC");
        }
        java.util.UUID npcId = java.util.UUID.randomUUID();
        npc.setUUID(npcId);
        npc.initializeProfile("Hazard Route", -1);
        npc.setNoAi(true);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);
        NpcProfile profile = new NpcProfile(npcId.toString(), "Hazard Route", -1,
                origin.getX(), origin.getY(), origin.getZ());
        BlockPos target = origin.offset(10, 0, 0);

        List<NpcPathfindingEngine.RouteStep> route =
                NpcPathfindingEngine.previewPathForTesting(level, npc, profile, target);
        require(!route.isEmpty(), "A* failed to route around hazards and the shallow water pool");
        require(route.stream().noneMatch(step -> step.action() == NpcPathfindingEngine.Action.BREAK),
                "route attempted to break through a hazard: " + route);
        for (NpcPathfindingEngine.RouteStep step : route) {
            BlockPos feet = step.destination();
            BlockState feetState = level.getBlockState(feet);
            BlockState floorState = level.getBlockState(feet.below());
            require(!NpcPathfindingEngine.isHazardousBlock(feetState)
                            && !NpcPathfindingEngine.isHazardousBlock(floorState)
                            && level.getFluidState(feet).isEmpty()
                            && level.getFluidState(feet.below()).isEmpty(),
                    "A* route enters hazardous or fluid cell: " + step
                            + ", feet=" + feetState + ", floor=" + floorState);
        }

        BlockPos dryStone = origin.offset(0, 0, -2);
        level.setBlock(dryStone, Blocks.STONE.defaultBlockState(), 3);
        require(NpcPathfindingEngine.canBreakForNavigation(level, dryStone),
                "dry natural stone should be a valid path-clearing candidate");
        level.setBlock(dryStone.east(), Blocks.WATER.defaultBlockState(), 3);
        require(!NpcPathfindingEngine.canBreakForNavigation(level, dryStone),
                "route clearing was allowed to break a block directly beside water");

        BlockPos lavaEdgeStone = origin.offset(0, 0, -3);
        level.setBlock(lavaEdgeStone, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(lavaEdgeStone.west(), Blocks.LAVA.defaultBlockState(), 3);
        require(!NpcPathfindingEngine.canBreakForNavigation(level, lavaEdgeStone),
                "route clearing was allowed to break a block directly beside lava");

        try {
            require(level.addFreshEntity(npc), "server rejected environmental-navigation NPC");
            NpcPathfindingEngine.NavigationResult start =
                    NpcPathfindingEngine.navigateToPosition(level, npc, profile, target, 1.0D);
            require(start != NpcPathfindingEngine.NavigationResult.BLOCKED,
                    "live NPC could not start the environmental detour: "
                            + start + ", action=" + profile.lastAction);
            float startingHealth = npc.getHealth();
            helper.runAfterDelay(10, () -> pollEnvironmentalNavigation(
                    helper, level, npc, profile, target, startingHealth, forcedChunks, 180));
        } catch (RuntimeException exception) {
            npc.discard();
            releaseGameTestArea(level, forcedChunks);
            throw exception;
        }
    }

    private static void pollEnvironmentalNavigation(
            GameTestHelper helper, ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
            BlockPos target, float startingHealth, int[] forcedChunks, int ticksRemaining) {
        try {
            require(npc.isAlive() && !npc.isRemoved(),
                    "NPC died or was removed while traversing the hazard corridor");
            BlockPos feet = npc.blockPosition();
            BlockState feetState = level.getBlockState(feet);
            BlockState floorState = level.getBlockState(feet.below());
            boolean temporarilyFlooded = level.getFluidState(feet)
                    .is(net.minecraft.tags.FluidTags.WATER);
            require((!NpcPathfindingEngine.isHazardousBlock(feetState) || temporarilyFlooded)
                            && !NpcPathfindingEngine.isHazardousBlock(floorState)
                            && level.getFluidState(feet.below()).isEmpty(),
                    "live NPC entered a damaging hazard or unsafe support cell: position=" + npc.position()
                            + ", feet=" + feetState + ", floor=" + floorState);
            require(npc.getHealth() >= startingHealth,
                    "NPC took environmental damage while routing around hazards: "
                            + npc.getHealth() + "/" + startingHealth);

            double distanceSquared = npc.distanceToSqr(
                    target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D);
            if (distanceSquared <= 2.25D) {
                try {
                    require(npc.getPathfindingGoal() != null
                                    && target.equals(npc.getPathfindingGoal()),
                            "NPC reached the corridor end after losing its final navigation goal");
                    helper.succeed();
                } finally {
                    npc.discard();
                    releaseGameTestArea(level, forcedChunks);
                }
                return;
            }

            require(ticksRemaining > 0,
                    "NPC did not finish the live hazard detour before the tick budget expired: "
                            + "position=" + npc.position() + ", target=" + target
                            + ", remaining=" + ticksRemaining + ", action=" + profile.lastAction);
            NpcPathfindingEngine.NavigationResult result =
                    NpcPathfindingEngine.navigateToPosition(level, npc, profile, target, 1.0D);
            require(result != NpcPathfindingEngine.NavigationResult.BLOCKED,
                    "NPC became blocked during the live hazard detour: "
                            + result + ", position=" + npc.position()
                            + ", target=" + target + ", action=" + profile.lastAction);
            helper.runAfterDelay(10, () -> pollEnvironmentalNavigation(
                    helper, level, npc, profile, target, startingHealth, forcedChunks,
                    ticksRemaining - 10));
        } catch (RuntimeException exception) {
            npc.discard();
            releaseGameTestArea(level, forcedChunks);
            throw exception;
        }
    }

    private static void verifyNavigationJumpAndSafeDrop(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(2, 1, 2);
        level.getChunkAt(origin);

        // A one-block rise requires a jump transition.
        for (int x = 0; x <= 8; x++) {
            level.setBlock(origin.offset(x, -1, 0), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(origin.offset(x, 0, 0), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(origin.offset(x, 1, 0), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(origin.offset(x, 2, 0), Blocks.AIR.defaultBlockState(), 3);
        }
        for (int x = 2; x <= 8; x++) {
            level.setBlock(origin.offset(x, -1, 0), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(origin.offset(x, 0, 0), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(origin.offset(x, 1, 0), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(origin.offset(x, 2, 0), Blocks.AIR.defaultBlockState(), 3);
        }

        SmartPlayerEntity jumper = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(jumper != null, "could not create jump-route NPC");
        jumper.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        NpcProfile jumpProfile = new NpcProfile("10000000-0000-0000-0000-000000000842",
                "Jump Route", -1, origin.getX(), origin.getY(), origin.getZ());
        List<NpcPathfindingEngine.RouteStep> jumpRoute =
                NpcPathfindingEngine.previewPathForTesting(level, jumper, jumpProfile, origin.offset(7, 1, 0));
        require(jumpRoute.stream().anyMatch(step -> step.action() == NpcPathfindingEngine.Action.JUMP),
                "A* did not include a one-block jump to reach the raised platform: " + jumpRoute);
        jumper.discard();

        // Separate three-block descent with a fully clear landing column.
        BlockPos highStart = origin.offset(0, 12, 3);
        for (int x = 0; x <= 4; x++) {
            BlockPos floor = highStart.offset(x, -1, 0);
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(floor.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(floor.above(2), Blocks.AIR.defaultBlockState(), 3);
        }
        for (int x = 5; x <= 9; x++) {
            BlockPos floor = highStart.offset(x, -4, 0);
            level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);
            for (int dy = 1; dy <= 4; dy++)
                level.setBlock(floor.above(dy), Blocks.AIR.defaultBlockState(), 3);
        }

        SmartPlayerEntity dropper = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(dropper != null, "could not create safe-drop NPC");
        dropper.snapTo(highStart.getX() + 0.5D, highStart.getY(), highStart.getZ() + 0.5D, 0.0F, 0.0F);
        NpcProfile dropProfile = new NpcProfile("10000000-0000-0000-0000-000000000843",
                "Drop Route", -1, highStart.getX(), highStart.getY(), highStart.getZ());
        List<NpcPathfindingEngine.RouteStep> dropRoute =
                NpcPathfindingEngine.previewPathForTesting(level, dropper, dropProfile,
                        highStart.offset(7, -3, 0));
        require(dropRoute.stream().anyMatch(step -> step.action() == NpcPathfindingEngine.Action.DROP),
                "A* did not plan the safe three-block descent: " + dropRoute);
        dropper.discard();
        helper.succeed();
    }

    private static void verifyNavigationLiveGoalRetarget(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO).offset(2, 1, 2);
        // Keep the entity in an entity-ticking area for the entire asynchronous movement
        // assertion. Merely loading a chunk is not enough for a live movement test.
        int[] forcedChunks = forceGameTestArea(level, origin);
        for (int x = -1; x <= 10; x++) {
            for (int z = -1; z <= 10; z++) {
                level.setBlock(origin.offset(x, -1, z), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(origin.offset(x, 0, z), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(origin.offset(x, 1, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) {
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("could not create navigation-retarget NPC");
        }
        NpcProfile profile = new NpcProfile("10000000-0000-0000-0000-000000000844",
                "Retarget Route", -1, origin.getX(), origin.getY(), origin.getZ());
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);
        npc.setNoAi(true); // The test drives navigation directly; suppress the background decision loop.
        try {
            require(level.addFreshEntity(npc), "server rejected navigation-retarget NPC");

        BlockPos firstGoal = origin.offset(8, 0, 0);
        NpcPathfindingEngine.NavigationResult first =
                NpcPathfindingEngine.navigateToPosition(level, npc, profile, firstGoal, 1.0D);
        require(first != NpcPathfindingEngine.NavigationResult.BLOCKED,
                "NPC could not start its first live route: " + first + ", " + profile.lastAction);
        require(firstGoal.equals(npc.getPathfindingGoal()),
                "first route did not retain its requested final goal");

        BlockPos secondGoal = origin.offset(0, 0, 8);
        NpcPathfindingEngine.NavigationResult second =
                NpcPathfindingEngine.navigateToPosition(level, npc, profile, secondGoal, 1.0D);
        require(second != NpcPathfindingEngine.NavigationResult.BLOCKED,
                "NPC could not abandon its old path and start the replacement route: "
                        + second + ", " + profile.lastAction);
        require(secondGoal.equals(npc.getPathfindingGoal()),
                "retarget left the stale first destination as the final goal");
        require(secondGoal.equals(npc.getNavigationWatchTarget()),
                "retarget kept watching the previous route segment");

        double startX = npc.getX();
        double startZ = npc.getZ();
        helper.runAfterDelay(20, () -> {
            try {
                require(npc.isAlive() && !npc.isRemoved(),
                        "NPC was removed before the retargeted movement could execute");
                require(npc.getZ() > startZ + 0.12D,
                        "accepted retarget did not produce physical movement toward the new northward goal: "
                                + "start=(" + startX + "," + startZ + "), current=" + npc.position()
                                + ", action=" + profile.lastAction);
                require(Math.abs(npc.getX() - startX) < 0.8D,
                        "NPC continued along the stale eastward path after retarget: "
                                + "startX=" + startX + ", current=" + npc.position());
                helper.succeed();
            } catch (RuntimeException exception) {
                throw exception;
            } finally {
                npc.discard();
                releaseGameTestArea(level, forcedChunks);
            }
        });
        } catch (RuntimeException exception) {
            npc.discard();
            releaseGameTestArea(level, forcedChunks);
            throw exception;
        }
    }

    private static void verifyNavigationPlacesRealScaffold(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        // Keep this synchronous fixture inside the real world border and avoid changing
        // the shared border while other GameTests are dropping and checking ItemEntities.
        BlockPos floor = new BlockPos(400, 64, 400);
        level.getChunkAt(floor);
        level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);
        BlockPos support = floor.east().above();
        level.setBlock(support.below(), Blocks.STONE.defaultBlockState(), 3);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create scaffold-test NPC");
        NpcProfile profile = new NpcProfile("00000000-0000-0000-0000-000000000782",
                "Scaffold Test", -1, floor.getX(), floor.getY() + 1, floor.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.addItem("minecraft:cobblestone", 2);
        data.profiles.put(profile.uuid, profile);
        npc.setUUID(UUID.fromString(profile.uuid));
        npc.initializeProfile("Scaffold Test", -1);
        npc.snapTo(floor.getX() + 0.5D, floor.getY() + 1.0D, floor.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(npc), "server rejected scaffold-test NPC");

        require(NpcPathfindingEngine.placeSupportForTesting(level, npc, profile, support),
                "NPC did not place a support block from its inventory; npc=" + npc.blockPosition()
                        + ", support=" + support + ", below=" + level.getBlockState(support.below())
                        + ", supportState=" + level.getBlockState(support)
                        + ", itemCount=" + profile.countItem("minecraft:cobblestone")
                        + ", positionLoaded=" + level.hasChunkAt(support)
                        + ", belowLoaded=" + level.hasChunkAt(support.below())
                        + ", borderContains=" + level.getWorldBorder().isWithinBounds(support)
                        + ", supportFluid=" + level.getFluidState(support));
        require(level.getBlockState(support).is(Blocks.COBBLESTONE),
                "scaffold block was not placed at the requested supported position");
        require(profile.countItem("minecraft:cobblestone") == 1,
                "scaffold placement did not consume exactly one real block");
        require(data.isPlayerPlacedBlock(level.dimension().identifier().toString(), support),
                "NPC scaffold was not tracked as a placed block");
        npc.discard();
        data.profiles.remove(profile.uuid);
        data.changed();
        helper.succeed();
    }

    private static void verifyGroundItemPickup(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos floor = helper.absolutePos(BlockPos.ZERO);
        level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create NPC for ground-item pickup test");
        npc.initializeProfile("Pickup Test NPC", -1);
        npc.snapTo(floor.getX() + 0.5D, floor.getY() + 1.0D,
                floor.getZ() + 0.5D, 0.0F, 0.0F);

        NpcProfile profile = new NpcProfile(UUID.randomUUID().toString(), "Pickup Test NPC", -1,
                floor.getX(), floor.getY() + 1, floor.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        data.profiles.put(profile.uuid, profile);
        java.util.UUID npcId = UUID.fromString(profile.uuid);
        npc.setUUID(npcId);
        npc.setSmartPlayersEquipmentInitialized(true);
        Map<String, Integer> previousInventory = new java.util.HashMap<>(profile.inventory);
        List<dev.shuterok.smartplayers.data.NpcStoredStack> previousRichInventory =
                profile.richInventory.stream().map(dev.shuterok.smartplayers.data.NpcStoredStack::copy).toList();
        String previousEquippedTool = profile.equippedTool;
        int previousEquippedToolDamage = profile.equippedToolDamage;
        String previousEquippedToolData = profile.equippedToolData;
        int previousHunger = profile.hunger;
        String previousProfession = profile.profession;
        String previousCommandMode = profile.commandMode;
        boolean previousAlive = profile.alive;
        boolean previousHomeBuilt = profile.homeBuilt;
        boolean previousHomeFurnished = profile.homeFurnished;
        profile.inventory.clear();
        profile.richInventory.clear();
        profile.equippedTool = "";
        profile.equippedToolDamage = 0;
        profile.equippedToolData = "";
        profile.hunger = 100;
        profile.profession = "wanderer";
        profile.commandMode = "autonomous";
        profile.alive = true;
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        npc.setTarget(null);
        npc.getNavigation().stop();
        npc.setNextItemPickupSearch(0L);
        require(level.addFreshEntity(npc), "server rejected pickup-test NPC");

        ItemEntity diamondBlock = new ItemEntity(level,
                npc.getX() + 0.1D, npc.getY(), npc.getZ() + 0.1D,
                new ItemStack(Items.DIAMOND_BLOCK));
        ItemEntity gravel = new ItemEntity(level,
                npc.getX() + 0.35D, npc.getY(), npc.getZ() + 0.35D,
                new ItemStack(Items.GRAVEL));
        require(level.addFreshEntity(diamondBlock), "server rejected diamond-block drop");
        require(level.addFreshEntity(gravel), "server rejected gravel drop");
        require(npc.getUUID().toString().equals(profile.uuid),
                "pickup test entity UUID does not match the selected profile");
        require(data.profile(npc.getUUID().toString()) == profile,
                "pickup test entity did not resolve to the selected profile");

        // Exercise one authoritative brain decision immediately, then allow normal entity ticks too.
        LiveNpcBrain.tick(npc);

        helper.runAfterDelay(80, () -> {
            require(profile.countItem("minecraft:diamond_block") == 1,
                    "live NPC did not move diamond block; action=" + profile.lastAction
                            + ", target=" + npc.getPickupTarget()
                            + ", diamondAlive=" + diamondBlock.isAlive()
                            + ", diamondStack=" + diamondBlock.getItem()
                            + ", entityUuid=" + npc.getUUID()
                            + ", profileUuid=" + profile.uuid
                            + ", searchAt=" + npc.getNextItemPickupSearch()
                            + ", nearbyDrops=" + level.getEntitiesOfClass(ItemEntity.class,
                                    npc.getBoundingBox().inflate(9.0D)).size()
                            + ", inventory=" + profile.inventory);
            require(diamondBlock.isRemoved() || diamondBlock.getItem().isEmpty(),
                    "diamond-block ItemEntity still contains the collected item");
            require(profile.countItem("minecraft:gravel") == 0
                            && gravel.isAlive() && gravel.getItem().getCount() == 1,
                    "low-priority gravel was collected or lost; profileCount="
                            + profile.countItem("minecraft:gravel") + ", alive=" + gravel.isAlive()
                            + ", stack=" + gravel.getItem() + ", lastAction=" + profile.lastAction);

            // A completely full inventory must not prevent an NPC from eating a nearby dropped meal.
            profile.inventory.clear();
            profile.richInventory.clear();
            profile.addItem("minecraft:oak_log", NpcProfile.INVENTORY_SLOTS * 64);
            profile.hunger = 60;
            profile.health = 18;
            npc.setHealth(18.0F);
            ItemEntity emergencyFood = new ItemEntity(level,
                    npc.getX() + 0.1D, npc.getY(), npc.getZ() + 0.1D,
                    new ItemStack(Items.SWEET_BERRIES));
            require(level.addFreshEntity(emergencyFood), "server rejected emergency food drop");
            npc.setTarget(null);
            npc.setPickupTarget(emergencyFood);
            LiveNpcBrain.tick(npc);
            require(profile.hunger == 72 && profile.health == 20
                            && npc.getHealth() == 20.0F
                            && (emergencyFood.isRemoved() || emergencyFood.getItem().isEmpty()),
                    "full-inventory NPC failed to eat and recover from a nearby food drop; hunger="
                            + profile.hunger + ", profileHealth=" + profile.health
                            + ", entityHealth=" + npc.getHealth()
                            + ", itemAlive=" + emergencyFood.isAlive()
                            + ", stack=" + emergencyFood.getItem()
                            + ", action=" + profile.lastAction);

            // Now isolate the full ItemStack transfer path from target competition.
            profile.inventory.clear();
            profile.richInventory.clear();
            profile.hunger = 100;
            ItemStack damagedPickaxeStack = new ItemStack(Items.DIAMOND_PICKAXE);
            damagedPickaxeStack.setDamageValue(137);
            ItemEntity damagedPickaxe = new ItemEntity(level,
                    npc.getX() + 0.1D, npc.getY(), npc.getZ() + 0.1D, damagedPickaxeStack);
            require(level.addFreshEntity(damagedPickaxe), "server rejected damaged pickaxe drop");
            npc.setTarget(null);
            npc.getNavigation().stop();
            npc.setPickupTarget(damagedPickaxe);
            int slotsBeforePickaxe = profile.usedInventorySlots();
            LiveNpcBrain.tick(npc);
            require(profile.richInventory.stream().anyMatch(stack -> stack != null
                            && "minecraft:diamond_pickaxe".equals(stack.itemId)
                            && stack.toItemStack().getDamageValue() == 137),
                    "live NPC did not preserve the damaged pickaxe components in its rich inventory; "
                            + "action=" + profile.lastAction
                            + ", target=" + npc.getPickupTarget()
                            + ", itemAlive=" + damagedPickaxe.isAlive()
                            + ", stack=" + damagedPickaxe.getItem()
                            + ", slotsBefore=" + slotsBeforePickaxe
                            + ", slotsAfter=" + profile.usedInventorySlots()
                            + ", items=" + profile.itemIds());
            require(damagedPickaxe.isRemoved() || damagedPickaxe.getItem().isEmpty(),
                    "damaged pickaxe ItemEntity still contains the collected tool");
            npc.discard();
            diamondBlock.discard();
            gravel.discard();
            damagedPickaxe.discard();
            emergencyFood.discard();
            profile.inventory.clear();
            profile.inventory.putAll(previousInventory);
            profile.richInventory.clear();
            profile.richInventory.addAll(previousRichInventory);
            profile.equippedTool = previousEquippedTool;
            profile.equippedToolDamage = previousEquippedToolDamage;
            profile.equippedToolData = previousEquippedToolData;
            profile.hunger = previousHunger;
            profile.profession = previousProfession;
            profile.commandMode = previousCommandMode;
            profile.alive = previousAlive;
            profile.homeBuilt = previousHomeBuilt;
            profile.homeFurnished = previousHomeFurnished;
            data.profiles.remove(profile.uuid);
            data.changed();
            helper.succeed();
        });
    }

    private static void verifyLootOverflow(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Keep this test inside the actual 2000 x 2000 play area. A real spawned ItemEntity
        // outside the survival border is rejected/removed even if addFreshEntity accepts it.
        BlockPos dropPosition = new BlockPos(750, 65, 750);
        // Keep the 8-block farm cleanup radius away from the separate item-drop platform;
        // otherwise clearing the farm footprint removes the drop platform's support block.
        BlockPos farmCenter = dropPosition.offset(20, 0, 0);
        int minChunkX = (dropPosition.getX() >> 4) - 1;
        int maxChunkX = (farmCenter.getX() >> 4) + 1;
        int minChunkZ = (dropPosition.getZ() >> 4) - 1;
        int maxChunkZ = (dropPosition.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        level.getChunkAt(dropPosition);
        level.setBlock(dropPosition.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(dropPosition, Blocks.AIR.defaultBlockState(), 3);

        NpcProfile profile = new NpcProfile("loot-overflow-test", "Overflow", -1,
                dropPosition.getX(), dropPosition.getY(), dropPosition.getZ());
        profile.addItem("minecraft:oak_log", NpcProfile.INVENTORY_SLOTS * 64);
        require(profile.usedInventorySlots() == NpcProfile.INVENTORY_SLOTS,
                "test NPC inventory did not fill all 36 slots");

        NpcLootCollection.collectOrDrop(level, dropPosition, profile,
                java.util.Map.of("minecraft:diamond", 1, "minecraft:raw_iron", 3));
        require(profile.countItem("minecraft:diamond") == 0
                        && profile.countItem("minecraft:raw_iron") == 0,
                "overflowing loot was inserted into a full inventory");

        // NpcFarming searches an 8-block radius. Clear the complete test footprint first,
        // because generated terrain can contain unrelated village crops whose drops would
        // correctly appear elsewhere in the search radius and invalidate this isolated check.
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                for (int dy = -2; dy <= 3; dy++) {
                    level.setBlock(farmCenter.offset(dx, dy, dz),
                            Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        level.setBlock(farmCenter.below(), Blocks.FARMLAND.defaultBlockState(), 3);
        level.setBlock(farmCenter, Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, 7), 3);
        NpcProfile farmer = new NpcProfile("full-farm-overflow", "Full Farmer", -1,
                farmCenter.getX(), farmCenter.getY(), farmCenter.getZ());
        farmer.profession = "farmer";
        farmer.homeBuilt = true;
        farmer.homeFurnished = true;
        farmer.homeX = farmCenter.getX();
        farmer.homeY = farmCenter.getY();
        farmer.homeZ = farmCenter.getZ();
        farmer.structureSites.put("farmstead", "built|" + farmCenter.getX() + "|"
                + farmCenter.getY() + "|" + farmCenter.getZ());
        farmer.addItem("minecraft:oak_log", NpcProfile.INVENTORY_SLOTS * 64);
        require(farmer.usedInventorySlots() == NpcProfile.INVENTORY_SLOTS
                        && farmer.inventoryRoomForItem("minecraft:wheat") == 0
                        && farmer.inventoryRoomForItem("minecraft:wheat_seeds") == 0,
                "farm-overflow fixture inventory was not actually full; slots="
                        + farmer.usedInventorySlots() + ", total=" + farmer.totalItems()
                        + ", wheatRoom=" + farmer.inventoryRoomForItem("minecraft:wheat")
                        + ", seedRoom=" + farmer.inventoryRoomForItem("minecraft:wheat_seeds")
                        + ", inventory=" + farmer.inventory);
        farmer.lastFarmWorkTick = level.getGameTime() - 1_000L;
        require(NpcFarming.workFarm(level, farmer),
                "full-inventory farmer did not harvest mature wheat");
        require(farmer.countItem("minecraft:wheat") == 0
                        && farmer.countItem("minecraft:wheat_seeds") == 0,
                "full-inventory farmer silently retained or lost farm drops");

        // Both normal drops and farm overflow are now real ItemEntities. Wait one tick for
        // the ServerLevel entity manager to publish all addFreshEntity insertions.
        helper.runAfterDelay(2, () -> {
            try {
                net.minecraft.world.phys.AABB bounds = new net.minecraft.world.phys.AABB(
                        dropPosition.getX() + 0.1D, dropPosition.getY() + 0.1D, dropPosition.getZ() + 0.1D,
                        dropPosition.getX() + 0.9D, dropPosition.getY() + 0.9D, dropPosition.getZ() + 0.9D);
                long dropped = loadedItemCount(level, bounds,
                        item -> item.getItem().is(Items.DIAMOND) || item.getItem().is(Items.RAW_IRON));
                require(dropped == 4L,
                        "full inventory loot was not dropped into the world; expected=4, found="
                                + dropped + ", action=" + profile.lastAction
                                + ", nearby=" + loadedItemDiagnostics(level, bounds.minX - 2,
                                        bounds.minY - 2, bounds.minZ - 2,
                                        bounds.maxX + 2, bounds.maxY + 2, bounds.maxZ + 2));

                double farmMinX = farmCenter.getX() - 2.0D;
                double farmMinY = farmCenter.getY() - 2.0D;
                double farmMinZ = farmCenter.getZ() - 2.0D;
                double farmMaxX = farmCenter.getX() + 3.0D;
                double farmMaxY = farmCenter.getY() + 3.0D;
                double farmMaxZ = farmCenter.getZ() + 3.0D;
                List<ItemEntity> nearbyFarmItems = loadedItems(level, farmMinX, farmMinY, farmMinZ,
                        farmMaxX, farmMaxY, farmMaxZ);
                long farmDrops = nearbyFarmItems.stream()
                        .filter(item -> item.getItem().is(Items.WHEAT)
                                || item.getItem().is(Items.WHEAT_SEEDS))
                        .mapToLong(item -> item.getItem().getCount()).sum();
                require(farmDrops >= 2L,
                        "farm overflow was not dropped as real wheat and seed items; found="
                                + farmDrops + ", action=" + farmer.lastAction
                                + ", slots=" + farmer.usedInventorySlots()
                                + ", total=" + farmer.totalItems()
                                + ", wheat=" + farmer.countItem("minecraft:wheat")
                                + ", seeds=" + farmer.countItem("minecraft:wheat_seeds")
                                + ", wheatRoom=" + farmer.inventoryRoomForItem("minecraft:wheat")
                                + ", seedRoom=" + farmer.inventoryRoomForItem("minecraft:wheat_seeds")
                                + ", border=" + level.getWorldBorder().getCenterX() + ","
                                    + level.getWorldBorder().getCenterZ() + ","
                                    + level.getWorldBorder().getSize()
                                + ", farm=" + farmCenter + ", chunkLoaded=" + level.hasChunkAt(farmCenter)
                                + ", inventory=" + farmer.inventory
                                + ", pending=" + farmer.structureSites.entrySet().stream()
                                    .filter(entry -> entry.getKey().startsWith("pending_world_drop:"))
                                    .toList()
                                + ", nearby=" + nearbyFarmItems.stream().map(item ->
                                    BuiltInRegistries.ITEM.getKey(item.getItem().getItem())
                                            + "x" + item.getItem().getCount() + "@" + item.position())
                                    .toList());
                helper.succeed();
            } finally {
                for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
                    if (entity instanceof ItemEntity item
                            && item.getX() >= dropPosition.getX() - 2
                            && item.getX() <= farmCenter.getX() + 3
                            && item.getY() >= dropPosition.getY() - 2
                            && item.getY() <= dropPosition.getY() + 3
                            && item.getZ() >= dropPosition.getZ() - 2
                            && item.getZ() <= dropPosition.getZ() + 2) {
                        item.discard();
                    }
                }
                for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                    for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                        level.setChunkForced(cx, cz, false);
                    }
                }
            }
        });
    }

    private static List<ItemEntity> loadedItems(ServerLevel level,
                                                        double minX, double minY, double minZ,
                                                        double maxX, double maxY, double maxZ) {
        List<ItemEntity> result = new java.util.ArrayList<>();
        if (level == null) return result;
        for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
            if (!(entity instanceof ItemEntity item) || !item.isAlive()) continue;
            if (item.getX() < minX || item.getX() > maxX
                    || item.getY() < minY || item.getY() > maxY
                    || item.getZ() < minZ || item.getZ() > maxZ) continue;
            result.add(item);
        }
        return result;
    }

    private static long loadedItemCount(ServerLevel level, net.minecraft.world.phys.AABB bounds,
                                        java.util.function.Predicate<ItemEntity> filter) {
        long count = 0L;
        for (ItemEntity item : loadedItems(level, bounds.minX, bounds.minY, bounds.minZ,
                bounds.maxX, bounds.maxY, bounds.maxZ)) {
            if (filter.test(item)) count += item.getItem().getCount();
        }
        return count;
    }

    private static List<String> loadedItemDiagnostics(ServerLevel level,
                                                       double minX, double minY, double minZ,
                                                       double maxX, double maxY, double maxZ) {
        return loadedItems(level, minX, minY, minZ, maxX, maxY, maxZ).stream()
                .map(item -> BuiltInRegistries.ITEM.getKey(item.getItem().getItem())
                        + "x" + item.getItem().getCount() + "@" + item.position())
                .toList();
    }

    private static void verifyEnchantingProgression(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(4, 1, 4));
        level.setBlock(base.offset(0, 1, 0), Blocks.ENCHANTING_TABLE.defaultBlockState(), 3);
        for (BlockPos offset : List.of(
                new BlockPos(-2, 1, 0), new BlockPos(2, 1, 0),
                new BlockPos(0, 1, -2), new BlockPos(0, 1, 2),
                new BlockPos(-2, 1, -2), new BlockPos(2, 1, -2),
                new BlockPos(-2, 1, 2), new BlockPos(2, 1, 2),
                new BlockPos(-2, 1, -1), new BlockPos(-2, 1, 1),
                new BlockPos(2, 1, -1), new BlockPos(2, 1, 1),
                new BlockPos(-1, 1, -2), new BlockPos(1, 1, -2),
                new BlockPos(-1, 1, 2))) {
            level.setBlock(base.offset(offset), Blocks.BOOKSHELF.defaultBlockState(), 3);
        }

        NpcProfile profile = new NpcProfile("enchanting-test", "Enchanter", -1,
                base.getX(), base.getY(), base.getZ());
        profile.profession = "builder";
        profile.structureSites.put("enchanting_hall",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
        profile.experiencePoints = dev.shuterok.smartplayers.sim.NpcExperienceProgression.pointsForLevel(30);
        profile.addItem("minecraft:lapis_lazuli", 3);
        ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        profile.equippedTool = "minecraft:diamond_pickaxe";
        profile.equippedToolDamage = 0;
        profile.equippedToolData = dev.shuterok.smartplayers.data.NpcStoredStack.encodeSingle(
                pickaxe, level.registryAccess());

        require(dev.shuterok.smartplayers.sim.NpcEnchantingProgression.canEnchant(profile),
                "NPC with XP, lapis, a real hall and an unenchanted tool was not eligible");
        require(dev.shuterok.smartplayers.sim.NpcEnchantingProgression.enchantAtFacility(level, profile),
                "NPC did not apply a real vanilla table enchantment; reason=" + profile.lastAction);
        ItemStack enchanted = new dev.shuterok.smartplayers.data.NpcStoredStack(
                profile.equippedTool, 1, profile.equippedToolData,
                profile.equippedToolDamage).toItemStack(level.registryAccess());
        require(!enchanted.isEmpty()
                        && net.minecraft.world.item.enchantment.EnchantmentHelper.hasAnyEnchantments(enchanted),
                "enchantment data was not retained on the equipped ItemStack");
        require(profile.countItem("minecraft:lapis_lazuli") == 0,
                "enchanting did not consume the three lapis required for the top table slot");
        require(dev.shuterok.smartplayers.sim.NpcExperienceProgression.level(profile) == 27,
                "enchanting did not consume three XP levels");
        helper.succeed();
    }

    private static void verifyEnchantingMaterialCrafting(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(4, 1, 4));
        BlockPos tablePos = base.offset(-1, 1, -1);
        level.setBlock(tablePos, Blocks.CRAFTING_TABLE.defaultBlockState(), 3);

        NpcProfile profile = new NpcProfile("enchant-material-test", "Enchanter", -1,
                base.getX(), base.getY(), base.getZ());
        profile.profession = "builder";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.structureSites.put("workshop",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
        profile.structureSites.put("warehouse",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
        profile.structureSites.put("smithy",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());

        // Four books supply one bookshelf (three books) and one vanilla enchanting table.
        // Fourteen shelves are already held; the NPC must craft the fifteenth shelf and table.
        profile.addItem("minecraft:bookshelf", 14);
        profile.addItem("minecraft:sugar_cane", 12);
        profile.addItem("minecraft:leather", 4);
        profile.addItem("minecraft:birch_planks", 6);
        profile.addItem("minecraft:diamond", 2);
        profile.addItem("minecraft:obsidian", 4);
        profile.addItem("minecraft:oak_log", 24);
        profile.addItem("minecraft:cobblestone", 48);

        require("enchanting_hall".equals(NpcSettlementBuilder.nextDesiredFacilityId(profile)),
                "prepared NPC did not reach the enchanting-hall facility in its progression order");
        for (int step = 0; step < 10; step++) {
            require(NpcRecipeCrafting.canProgress(level, profile),
                    "NPC could not continue the real enchanting material recipe chain at step " + step);
            require(NpcRecipeCrafting.workAtCraftingTable(level, profile),
                    "NPC failed a vanilla paper/book/bookshelf/enchanting-table recipe at step " + step
                            + "; reason=" + profile.lastAction);
        }

        require(profile.countItem("minecraft:bookshelf") == 15,
                "enchanting preparation did not produce the fifteenth real bookshelf");
        require(profile.countItem("minecraft:enchanting_table") == 1,
                "enchanting preparation did not craft the real enchanting table");
        require(profile.countItem("minecraft:book") == 0
                        && profile.countItem("minecraft:paper") == 0
                        && profile.countItem("minecraft:sugar_cane") == 0
                        && profile.countItem("minecraft:leather") == 0,
                "paper and book ingredients were not consumed by vanilla recipes");
        require(profile.countItem("minecraft:birch_planks") == 0
                        && profile.countItem("minecraft:diamond") == 0
                        && profile.countItem("minecraft:obsidian") == 0,
                "bookshelf/table recipes did not consume the actual wood/diamond/obsidian ingredients");
        require(NpcSettlementBuilder.canAfford(profile, "enchanting_hall"),
                "NPC with fifteen real shelves and a real enchanting table could not afford the hall");
        require(NpcSettlementBuilder.planNextVirtual(profile),
                "NPC could not reserve and plan the enchanting hall after crafting its special supplies");
        require(profile.countItem("minecraft:bookshelf") == 0
                        && profile.countItem("minecraft:enchanting_table") == 0,
                "enchanting hall construction did not consume all fifteen shelves and the table");
        require(profile.countItem("minecraft:oak_log") == 0
                        && profile.countItem("minecraft:cobblestone") == 0,
                "enchanting hall construction did not consume its material budget");
        require(profile.countItem("minecraft:diamond") == 0
                        && profile.countItem("minecraft:obsidian") == 0,
                "hall construction incorrectly required the already-consumed table ingredients again");
        helper.succeed();
    }

    private static void verifyEquipmentProgression(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos base = helper.absolutePos(new BlockPos(4, 1, 4));
        level.setBlock(base.offset(1, 1, -1), Blocks.ANVIL.defaultBlockState(), 3);
        level.setBlock(base.offset(0, 1, -2), Blocks.SMITHING_TABLE.defaultBlockState(), 3);

        NpcProfile profile = new NpcProfile("equipment-test", "Smith", -1,
                base.getX(), base.getY(), base.getZ());
        profile.profession = "miner";
        profile.structureSites.put("smithy",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
        profile.experiencePoints = dev.shuterok.smartplayers.sim.NpcExperienceProgression.pointsForLevel(30);
        profile.equippedTool = "minecraft:diamond_pickaxe";
        ItemStack wornPickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        wornPickaxe.setDamageValue(300);
        profile.equippedToolDamage = 300;
        profile.equippedToolData = dev.shuterok.smartplayers.data.NpcStoredStack.encodeSingle(
                wornPickaxe, level.registryAccess());
        profile.addItem("minecraft:netherite_upgrade_smithing_template", 1);
        profile.addItem("minecraft:netherite_ingot", 1);

        require(NpcEquipmentProgression.canProgress(level, profile),
                "NPC with a real smithy and smithing template was not eligible");
        require(NpcEquipmentProgression.workAtFacility(level, profile),
                "real smithing-table upgrade did not run");
        require("minecraft:netherite_pickaxe".equals(profile.equippedTool),
                "smithing did not upgrade the diamond pickaxe to netherite");
        ItemStack netherite = new dev.shuterok.smartplayers.data.NpcStoredStack(
                profile.equippedTool, 1, profile.equippedToolData, profile.equippedToolDamage)
                .toItemStack(level.registryAccess());
        double originalWear = (double) wornPickaxe.getDamageValue() / wornPickaxe.getMaxDamage();
        double upgradedWear = (double) netherite.getDamageValue() / netherite.getMaxDamage();
        require(!netherite.isEmpty() && netherite.getDamageValue() == wornPickaxe.getDamageValue(),
                "vanilla smithing did not preserve the base item's exact damage component: original="
                        + wornPickaxe.getDamageValue() + ", upgraded=" + netherite.getDamageValue());
        require(profile.countItem("minecraft:netherite_upgrade_smithing_template") == 0
                        && profile.countItem("minecraft:netherite_ingot") == 0,
                "smithing did not consume the actual template and netherite ingot");

        var efficiency = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT)
                .getOrThrow(Enchantments.EFFICIENCY);
        ItemStack book = EnchantmentHelper.createBook(new EnchantmentInstance(efficiency, 2));
        require(book.is(Items.ENCHANTED_BOOK) && EnchantmentHelper.hasAnyEnchantments(book),
                "vanilla enchantment-book factory did not create an actual enchanted book");
        require(profile.addStack(book, level.registryAccess()) == 1,
                "NPC inventory rejected the actual enchanted book with live registry access");
        require(NpcEquipmentProgression.canProgress(level, profile),
                "real anvil did not recognize an applicable enchanted book");
        require(NpcEquipmentProgression.workAtFacility(level, profile),
                "real anvil did not apply an enchanted book");
        ItemStack enchanted = new dev.shuterok.smartplayers.data.NpcStoredStack(
                profile.equippedTool, 1, profile.equippedToolData, profile.equippedToolDamage)
                .toItemStack(level.registryAccess());
        require(net.minecraft.world.item.enchantment.EnchantmentHelper.hasAnyEnchantments(enchanted),
                "anvil book application lost enchantment components");
        require(profile.richInventory.stream().noneMatch(stack ->
                        "minecraft:enchanted_book".equals(stack.itemId)),
                "anvil did not consume the used enchanted book");

        // Stone tools are repaired with actual cobblestone at the real anvil.
        ItemStack stonePickaxe = new ItemStack(Items.STONE_PICKAXE);
        stonePickaxe.setDamageValue(100);
        profile.equippedTool = "minecraft:stone_pickaxe";
        profile.equippedToolDamage = stonePickaxe.getDamageValue();
        profile.equippedToolData = dev.shuterok.smartplayers.data.NpcStoredStack.encodeSingle(
                stonePickaxe, level.registryAccess());
        profile.addItem("minecraft:cobblestone", 1);
        require(NpcEquipmentProgression.canProgress(level, profile),
                "NPC with damaged stone tools and cobblestone was not eligible for anvil repair");
        require(NpcEquipmentProgression.workAtFacility(level, profile),
                "real anvil did not repair the stone pickaxe with cobblestone");
        ItemStack repairedStone = new dev.shuterok.smartplayers.data.NpcStoredStack(
                profile.equippedTool, 1, profile.equippedToolData, profile.equippedToolDamage)
                .toItemStack(level.registryAccess());
        require(repairedStone.getDamageValue() < 100
                        && profile.countItem("minecraft:cobblestone") == 0,
                "stone tool repair did not restore durability or consume its real repair material");

        // Wooden tools use an actual plank from the inventory rather than free repair.
        ItemStack woodenPickaxe = new ItemStack(Items.WOODEN_PICKAXE);
        woodenPickaxe.setDamageValue(50);
        profile.equippedTool = "minecraft:wooden_pickaxe";
        profile.equippedToolDamage = woodenPickaxe.getDamageValue();
        profile.equippedToolData = dev.shuterok.smartplayers.data.NpcStoredStack.encodeSingle(
                woodenPickaxe, level.registryAccess());
        profile.addItem("minecraft:oak_planks", 1);
        require(NpcEquipmentProgression.canProgress(level, profile),
                "NPC with damaged wooden tools and planks was not eligible for anvil repair");
        require(NpcEquipmentProgression.workAtFacility(level, profile),
                "real anvil did not repair the wooden pickaxe with planks");
        ItemStack repairedWooden = new dev.shuterok.smartplayers.data.NpcStoredStack(
                profile.equippedTool, 1, profile.equippedToolData, profile.equippedToolDamage)
                .toItemStack(level.registryAccess());
        require(repairedWooden.getDamageValue() < 50
                        && profile.countItem("minecraft:oak_planks") == 0,
                "wooden tool repair did not restore durability or consume its real plank");

        helper.succeed();
    }

    private static void verifyRealFurnaceSmelting(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos furnacePos = helper.absolutePos(new BlockPos(4, 1, 4));
        level.setBlock(furnacePos, Blocks.FURNACE.defaultBlockState(), 3);
        require(level.getBlockEntity(furnacePos) instanceof FurnaceBlockEntity,
                "a placed vanilla furnace did not create its real block entity");

        NpcProfile profile = new NpcProfile("furnace-test", "Smelter", -1,
                furnacePos.getX(), furnacePos.getY(), furnacePos.getZ());
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeX = furnacePos.getX() + 1;
        profile.homeY = furnacePos.getY() - 1;
        profile.homeZ = furnacePos.getZ() - 1;
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.structureSites.put("home_furnace",
                "built|" + furnacePos.getX() + "|" + furnacePos.getY() + "|" + furnacePos.getZ());
        profile.addItem("minecraft:raw_iron", 2);
        profile.addItem("minecraft:ancient_debris", 1);
        profile.addItem("minecraft:coal", 1);
        require(dev.shuterok.smartplayers.sim.NpcLootTable.dropsForBlock(
                        "minecraft:ancient_debris", RandomSource.create(1L))
                        .getOrDefault("minecraft:ancient_debris", 0) == 1,
                "mining ancient debris must yield the actual ancient debris block item");

        require(NpcFurnaceProcessing.canProgress(level, profile),
                "NPC with raw iron, coal and its real home furnace was not eligible");
        require(NpcFurnaceProcessing.workAtHomeFurnace(level, profile),
                "NPC could not load raw iron into the actual furnace");
        require(NpcFurnaceProcessing.workAtHomeFurnace(level, profile),
                "NPC could not fuel the actual furnace");
        FurnaceBlockEntity furnace = (FurnaceBlockEntity) level.getBlockEntity(furnacePos);
        require(furnace.getItem(0).is(Items.RAW_IRON) && furnace.getItem(0).getCount() == 2,
                "furnace input does not contain the two consumed raw iron items");
        require(furnace.getItem(1).is(Items.COAL),
                "furnace fuel slot does not contain the consumed coal");

        for (int tick = 0; tick < 240 && furnace.getItem(2).isEmpty(); tick++) {
            AbstractFurnaceBlockEntity.serverTick(level, furnacePos,
                    level.getBlockState(furnacePos), furnace);
        }
        helper.runAfterDelay(1, () -> {
            require(furnace.getItem(2).is(Items.IRON_INGOT)
                            && furnace.getItem(2).getCount() == 1,
                    "vanilla furnace server tick did not smelt raw iron; input="
                            + furnace.getItem(0) + ", fuel=" + furnace.getItem(1)
                            + ", output=" + furnace.getItem(2));
            require(NpcFurnaceProcessing.workAtHomeFurnace(level, profile),
                    "NPC could not collect the furnace's real iron ingot output");
            require(profile.countItem("minecraft:iron_ingot") == 1,
                    "smelted iron ingot was not transferred to the NPC inventory");
            require(profile.countItem("minecraft:raw_iron") == 0,
                    "raw iron was duplicated while moving through the furnace");
            require(furnace.getItem(0).getCount() == 1,
                    "the furnace lost the second queued raw iron item");

            // Finish the second iron smelt, then pass Ancient Debris through the same
            // vanilla furnace path; the expected output is netherite scrap, not a fake drop.
            for (int tick = 0; tick < 240 && furnace.getItem(2).isEmpty(); tick++) {
                AbstractFurnaceBlockEntity.serverTick(level, furnacePos,
                        level.getBlockState(furnacePos), furnace);
            }
            require(furnace.getItem(2).is(Items.IRON_INGOT),
                    "second raw iron did not finish smelting before ancient debris");
            require(NpcFurnaceProcessing.workAtHomeFurnace(level, profile),
                    "NPC could not collect the second vanilla iron ingot");
            require(profile.countItem("minecraft:iron_ingot") == 2,
                    "second vanilla iron ingot was lost");
            require(furnace.getItem(0).isEmpty(),
                    "furnace input should be empty before loading ancient debris");

            // The test explicitly provisions fresh fuel for the next distinct recipe;
            // it does not depend on the exact remainder of the previous burn cycle.
            profile.addItem("minecraft:coal", 1);
            require(NpcFurnaceProcessing.canProgress(level, profile),
                    "ancient debris and fuel were not recognized as smeltable furnace inputs");
            require(NpcFurnaceProcessing.workAtHomeFurnace(level, profile),
                    "NPC could not load actual ancient debris into the home furnace");
            require(furnace.getItem(0).is(Items.ANCIENT_DEBRIS),
                    "furnace input did not contain the actual ancient debris item");
            for (int tick = 0; tick < 240 && furnace.getItem(2).isEmpty(); tick++) {
                AbstractFurnaceBlockEntity.serverTick(level, furnacePos,
                        level.getBlockState(furnacePos), furnace);
            }
            require(furnace.getItem(2).is(Items.NETHERITE_SCRAP),
                    "vanilla furnace recipe did not turn ancient debris into netherite scrap");
            require(NpcFurnaceProcessing.workAtHomeFurnace(level, profile),
                    "NPC could not collect netherite scrap from the real furnace");
            require(profile.countItem("minecraft:netherite_scrap") == 1
                            && profile.countItem("minecraft:ancient_debris") == 0,
                    "ancient debris smelting duplicated or lost the resource");
            helper.succeed();
        });
    }

    private static void verifyVanillaNetherPortalFrame(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        WorldBorder border = level.getWorldBorder();
        double oldCenterX = border.getCenterX();
        double oldCenterZ = border.getCenterZ();
        double oldSize = border.getSize();
        try {
            BlockPos base = helper.absolutePos(new BlockPos(4, 1, 4));
            border.setCenter(base.getX() + 1.5D, base.getZ() + 0.5D);
            border.setSize(128.0D);

            // Standard 4 x 5 portal with no corner blocks: exactly ten real obsidian.
            for (int width = 1; width <= 2; width++) {
                level.setBlock(base.offset(width, 0, 0), Blocks.OBSIDIAN.defaultBlockState(), 3);
                level.setBlock(base.offset(width, 4, 0), Blocks.OBSIDIAN.defaultBlockState(), 3);
            }
            for (int height = 1; height <= 3; height++) {
                level.setBlock(base.offset(0, height, 0), Blocks.OBSIDIAN.defaultBlockState(), 3);
                level.setBlock(base.offset(3, height, 0), Blocks.OBSIDIAN.defaultBlockState(), 3);
            }
            for (int width = 1; width <= 2; width++) {
                for (int height = 1; height <= 3; height++) {
                    BlockPos interior = base.offset(width, height, 0);
                    // GameTest structures are embedded into the generated test world;
                    // explicitly clear the six portal cells before testing vanilla ignition.
                    level.setBlock(interior, Blocks.AIR.defaultBlockState(), 3);
                    require(level.getBlockState(interior).isAir(),
                            "portal interior could not be cleared before ignition: " + interior);
                }
            }

            BlockPos ignition = base.offset(1, 1, 0);
            level.setBlock(ignition, Blocks.FIRE.defaultBlockState(), 3);
            helper.runAfterDelay(1, () -> {
                int portalBlocks = 0;
                for (int width = 1; width <= 2; width++) {
                    for (int height = 1; height <= 3; height++) {
                        if (level.getBlockState(base.offset(width, height, 0)).is(Blocks.NETHER_PORTAL)) {
                            portalBlocks++;
                        }
                    }
                }
                require(portalBlocks == 6,
                        "vanilla fire did not activate all six portal blocks; found " + portalBlocks);
                helper.succeed();
            });
        } finally {
            // GameTest sites are allocated outside the real 2000 x 2000 play area.
            // This temporary border exists only while the synchronous test is running.
            border.setCenter(oldCenterX, oldCenterZ);
            border.setSize(oldSize);
        }
    }

    private static void verifyNetherStructureBounds(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerLevel nether = NpcDimensionPolicy.resolveLevel(
                overworld.getServer(), NpcDimensionPolicy.NETHER);
        require(nether != null, "vanilla Nether server level was not available");

        BlockPos origin = new BlockPos(0, 64, 0);
        require(NpcNetherExpedition.findNearestStructureWithinBounds(
                        overworld, origin, "fortress") == null,
                "Nether structure search was allowed in the Overworld");
        require(NpcNetherExpedition.findNearestStructureWithinBounds(
                        nether, new BlockPos(121, 64, 0), "fortress") == null,
                "Nether structure search accepted an origin outside the ±120 travel envelope");
        require(NpcNetherExpedition.findNearestStructureWithinBounds(
                        nether, origin, "stronghold") == null,
                "Nether structure search accepted a structure type outside the allowlist");

        BlockPos fortress = NpcNetherExpedition.findNearestStructureWithinBounds(
                nether, origin, "fortress");
        BlockPos bastion = NpcNetherExpedition.findNearestStructureWithinBounds(
                nether, origin, "bastion_remnant");
        require(fortress == null || NpcDimensionPolicy.withinTravelBounds(
                        NpcDimensionPolicy.NETHER, fortress.getX(), fortress.getZ()),
                "fortress locator returned a target outside the Nether boundary");
        require(bastion == null || NpcDimensionPolicy.withinTravelBounds(
                        NpcDimensionPolicy.NETHER, bastion.getX(), bastion.getZ()),
                "bastion locator returned a target outside the Nether boundary");
        helper.succeed();
    }

    private static void verifyNetherPiglinBarter(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerLevel nether = NpcDimensionPolicy.resolveLevel(
                overworld.getServer(), NpcDimensionPolicy.NETHER);
        require(nether != null, "vanilla Nether server level was not available");

        BlockPos floor = new BlockPos(0, 64, 0);
        // This fixture intentionally operates at Nether spawn rather than the remote
        // Overworld GameTest marker. Load the one test chunk explicitly so vanilla
        // EntityManager keeps the Piglin and NPC registered during subsequent ticks.
        // Production expedition code never requests this chunk load.
        nether.setChunkForced(0, 0, true);
        nether.getChunkAt(floor);
        // A forced chunk is loaded but is not necessarily entity-ticking when the
        // GameTest server has no real player in the Nether. Add a temporary NeoForge
        // FakePlayer in the same chunk so vanilla Piglin brain/EntityManager ticks run.
        net.minecraft.server.level.ServerPlayer netherTickAnchor =
                net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(nether);
        netherTickAnchor.snapTo(8.5D, 65.0D, 8.5D, 0.0F, 0.0F);
        if (!nether.getPlayers(player -> player == netherTickAnchor).contains(netherTickAnchor)) {
            nether.addNewPlayer(netherTickAnchor);
        }
        var mobGriefingRules = nether.getGameRules();
        boolean previousMobGriefing = mobGriefingRules.get(
                net.minecraft.world.level.gamerules.GameRules.MOB_GRIEFING);
        // Vanilla Piglins do not pick up dropped barter gold when mobGriefing is disabled.
        // Set the rule only for this fixture; production barter follows the real world rule.
        mobGriefingRules.set(net.minecraft.world.level.gamerules.GameRules.MOB_GRIEFING, true, nether.getServer());
        for (int dx = -4; dx <= 6; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                nether.setBlock(floor.offset(dx, 0, dz), Blocks.BLACKSTONE.defaultBlockState(), 3);
                // Nether spawn can contain natural ceiling/terrain blocks at this Y.
                // Clear four blocks of headroom so both mobs and the offered item share
                // the same floor height instead of being shifted apart by collision.
                for (int dy = 1; dy <= 4; dy++) {
                    nether.setBlock(floor.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(
                nether, EntitySpawnReason.EVENT);
        require(npc != null, "NPC could not be created for Piglin barter test");
        npc.initializeProfile("PiglinBarterTest", -1);
        npc.setNoAi(true);
        npc.snapTo(0.5D, 65.0D, 0.5D, 0.0F, 0.0F);
        require(nether.addFreshEntity(npc), "Nether rejected Piglin barter NPC");

        // Wait several full server ticks so the separately ticking Nether entity manager
        // has published the NPC before the Piglin fixture is created.
        // addFreshEntity schedules entity-manager registration for the next world tick.
        // Perform the barter only after both live entities are visible in the loaded registry.
        helper.runAfterDelay(5, () -> {
            for (net.minecraft.world.entity.Entity entity : nether.getAllEntities()) {
                if (entity instanceof net.minecraft.world.entity.monster.piglin.Piglin nearby
                        && nearby.isAlive() && nearby.distanceToSqr(npc) <= 100.0D) {
                    nearby.discard();
                }
            }

            net.minecraft.world.entity.monster.piglin.Piglin piglin =
                    (net.minecraft.world.entity.monster.piglin.Piglin) BuiltInRegistries.ENTITY_TYPE
                            .getValue(Identifier.parse("minecraft:piglin"))
                            .create(nether, EntitySpawnReason.EVENT);
            require(piglin != null && !piglin.isBaby(),
                    "barter test requires a real adult vanilla Piglin");
            piglin.setPersistenceRequired();
            piglin.setCanPickUpLoot(true);
            piglin.snapTo(2.5D, 65.0D, 0.5D, 180.0F, 0.0F);
            require(nether.addFreshEntity(piglin), "Nether rejected adult Piglin");

            // The Nether level has its own entity manager; allow its registration cycle to
            // complete before the authoritative loaded-entity search performs the barter.
            helper.runAfterDelay(5, () -> {
                List<net.minecraft.world.entity.monster.piglin.Piglin> visiblePiglins =
                        NpcNetherExpedition.nearbyAdultPiglins(nether, npc, 12.0D);
                require(nether.getEntity(piglin.getUUID()) == piglin && visiblePiglins.contains(piglin),
                        "Piglin fixture was not visible after entity registration; registered="
                                + (nether.getEntity(piglin.getUUID()) == piglin)
                                + ", alive=" + piglin.isAlive() + ", removed=" + piglin.isRemoved()
                                + ", piglinLevel=" + piglin.level().dimension().identifier()
                                + ", npc=" + npc.position() + ", piglin=" + piglin.position()
                                + ", lookupCount=" + visiblePiglins.size());

                NpcProfile profile = new NpcProfile(npc.getUUID().toString(), "PiglinBarterTest", -1,
                        0, 65, 0);
                profile.dimensionId = NpcDimensionPolicy.NETHER;
                profile.structureSites.put("nether_expedition_state", "exploring");
                profile.addItem("minecraft:gold_ingot", 1);

                long barterTick = Math.max(200L, nether.getGameTime() + 200L);
                NpcNetherExpedition.maintainPiglinBarter(nether, npc, profile, barterTick);
                require(profile.countItem("minecraft:gold_ingot") == 0,
                        "NPC did not spend exactly one real gold ingot for the Piglin offer; action="
                                + profile.lastAction + ", remaining=" + profile.countItem("minecraft:gold_ingot")
                                + ", state=" + profile.structureSites.get("nether_expedition_state")
                                + ", dimension=" + nether.dimension().identifier());
                require(profile.lastAction.contains("real gold ingot"),
                        "NPC profile did not record the actual Piglin offer");

                List<ItemEntity> offeredGold = new java.util.ArrayList<>();
                for (net.minecraft.world.entity.Entity entity : nether.getAllEntities()) {
                    if (entity instanceof ItemEntity item && item.isAlive()
                            && item.getItem().is(Items.GOLD_INGOT)
                            && item.distanceToSqr(piglin) <= 16.0D) offeredGold.add(item);
                }
                require(offeredGold.size() == 1,
                        "NPC did not spawn one real gold ItemEntity beside the Piglin");

                helper.runAfterDelay(60, () -> {
                    require(piglin.getOffhandItem().is(Items.GOLD_INGOT),
                            "adult Piglin did not pick up and admire the offered gold ingot; offhand="
                                    + piglin.getOffhandItem() + ", mainhand=" + piglin.getMainHandItem()
                                    + ", offeredItemAlive=" + offeredGold.getFirst().isAlive()
                                    + ", offeredItem=" + offeredGold.getFirst().getItem()
                                    + ", piglinTicks=" + piglin.tickCount
                                    + ", mobGriefing=" + nether.getGameRules().get(
                                        net.minecraft.world.level.gamerules.GameRules.MOB_GRIEFING)
                                    + ", itemPosition=" + offeredGold.getFirst().position()
                                    + ", piglinPosition=" + piglin.position());

                    helper.runAfterDelay(155, () -> {
                        List<ItemEntity> barterLoot = new java.util.ArrayList<>();
                        for (net.minecraft.world.entity.Entity entity : nether.getAllEntities()) {
                            if (entity instanceof ItemEntity item && item.isAlive()
                                    && !item.getItem().isEmpty() && !item.getItem().is(Items.GOLD_INGOT)
                                    && item.distanceToSqr(piglin) <= 256.0D) barterLoot.add(item);
                        }
                        require(piglin.getOffhandItem().isEmpty()
                                        && (barterLoot.size() > 0
                                            || !piglin.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET).isEmpty()
                                            || !piglin.getMainHandItem().is(Items.GOLDEN_SWORD)
                                                && !piglin.getMainHandItem().is(Items.CROSSBOW)),
                                "Piglin did not complete its vanilla bartering loot-table roll after admiring gold; "
                                        + "offhand=" + piglin.getOffhandItem()
                                        + ", mainhand=" + piglin.getMainHandItem()
                                        + ", boots=" + piglin.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.FEET)
                                        + ", droppedLoot=" + barterLoot.size()
                                        + ", originalGoldAlive=" + offeredGold.getFirst().isAlive());
                        npc.discard();
                        piglin.discard();
                        mobGriefingRules.set(net.minecraft.world.level.gamerules.GameRules.MOB_GRIEFING,
                                previousMobGriefing, nether.getServer());
                        netherTickAnchor.discard();
                        nether.setChunkForced(0, 0, false);
                        helper.succeed();
                    });
                });
            });
        });
    }

    private static void verifyNetherSafeDebrisDescent(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        ServerLevel nether = NpcDimensionPolicy.resolveLevel(
                overworld.getServer(), NpcDimensionPolicy.NETHER);
        require(nether != null, "vanilla Nether server level was not available");

        BlockPos origin = new BlockPos(0, 64, 0);
        BlockPos currentFloor = origin.below();
        BlockPos nextFeet = origin.east().below();
        BlockPos nextHead = nextFeet.above();
        BlockPos landingFloor = nextFeet.below();
        nether.setBlock(currentFloor, Blocks.BLACKSTONE.defaultBlockState(), 3);
        nether.setBlock(landingFloor, Blocks.BLACKSTONE.defaultBlockState(), 3);
        nether.setBlock(nextHead, Blocks.NETHERRACK.defaultBlockState(), 3);
        nether.setBlock(nextFeet, Blocks.NETHERRACK.defaultBlockState(), 3);
        nether.setBlock(new BlockPos(4, 12, 4), Blocks.ANCIENT_DEBRIS.defaultBlockState(), 3);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(
                nether, EntitySpawnReason.EVENT);
        require(npc != null, "NPC could not be created in the vanilla Nether");
        npc.initializeProfile("NetherDescentTest", -1);
        npc.snapTo(origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);
        require(nether.addFreshEntity(npc), "Nether rejected the descent-test NPC");

        NpcProfile profile = new NpcProfile(npc.getUUID().toString(), "NetherDescentTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        profile.profession = "miner";
        profile.equippedTool = "minecraft:diamond_pickaxe";
        profile.addItem("minecraft:netherite_upgrade_smithing_template", 1);
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND,
                new ItemStack(Items.DIAMOND_PICKAXE));

        require(nextHead.equals(LiveNpcBrain.findSafeNetherDescentTarget(
                        nether, npc, origin, profile)),
                "safe Nether descent must clear the upper doorway cell first");
        nether.setBlock(nextHead, Blocks.AIR.defaultBlockState(), 3);
        require(nextFeet.equals(LiveNpcBrain.findSafeNetherDescentTarget(
                        nether, npc, origin, profile)),
                "safe Nether descent must clear the lower feet cell second");
        nether.setBlock(nextFeet, Blocks.AIR.defaultBlockState(), 3);
        require(nextFeet.equals(LiveNpcBrain.findSafeNetherDescentPosition(
                        nether, npc, origin, profile)),
                "cleared stair must expose a one-block lower landing");

        nether.setBlock(landingFloor, Blocks.LAVA.defaultBlockState(), 3);
        require(LiveNpcBrain.findSafeNetherDescentTarget(
                        nether, npc, origin, profile) == null
                        && LiveNpcBrain.findSafeNetherDescentPosition(
                        nether, npc, origin, profile) == null,
                "Nether descent must reject a lava landing");
        nether.setBlock(landingFloor, Blocks.BLACKSTONE.defaultBlockState(), 3);
        nether.setBlock(nextFeet, Blocks.NETHERRACK.defaultBlockState(), 3);
        nether.setBlock(nextHead, Blocks.NETHERRACK.defaultBlockState(), 3);
        profile.equippedTool = "minecraft:iron_pickaxe";
        require(LiveNpcBrain.findSafeNetherDescentTarget(
                        nether, npc, origin, profile) == null,
                "ancient debris descent must require a diamond-tier pickaxe");

        // A target at Y=12 must remain reachable from the former Y=24 cutoff.
        profile.equippedTool = "minecraft:diamond_pickaxe";
        BlockPos midDepthOrigin = new BlockPos(0, 24, 8);
        BlockPos midDepthFloor = midDepthOrigin.below();
        BlockPos midDepthFeet = midDepthOrigin.east().below();
        BlockPos midDepthHead = midDepthFeet.above();
        BlockPos midDepthLanding = midDepthFeet.below();
        nether.setBlock(midDepthFloor, Blocks.BLACKSTONE.defaultBlockState(), 3);
        nether.setBlock(midDepthLanding, Blocks.BLACKSTONE.defaultBlockState(), 3);
        nether.setBlock(midDepthFeet, Blocks.NETHERRACK.defaultBlockState(), 3);
        nether.setBlock(midDepthHead, Blocks.NETHERRACK.defaultBlockState(), 3);
        require(midDepthHead.equals(LiveNpcBrain.findSafeNetherDescentTarget(
                        nether, npc, midDepthOrigin, profile)),
                "NPC at Y=24 did not continue descending toward real ancient debris at Y=12");

        npc.discard();
        helper.succeed();
    }

    private static void verifyRichInventory(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        String id = "npc-rich-inventory-" + UUID.randomUUID();
        NpcProfile profile = new NpcProfile(id, "Rich Inventory Test", -1, 0, 64, 0);
        ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        pickaxe.setDamageValue(137);
        require(profile.addStack(pickaxe) == 1, "rich inventory rejected a diamond pickaxe");
        require(profile.countItem("minecraft:diamond_pickaxe") == 1,
                "rich inventory count did not include damageable tools");
        require(profile.richItemStacks().size() == 1
                        && profile.richItemStacks().getFirst().getDamageValue() == 137,
                "rich inventory did not preserve the pickaxe durability");
        profile.profession = "miner";
        require(dev.shuterok.smartplayers.sim.NpcToolCrafting.craftBestTool(profile),
                "NPC did not choose its collected diamond pickaxe");
        require("minecraft:diamond_pickaxe".equals(profile.equippedTool)
                        && profile.equippedToolDamage == 137 && !profile.equippedToolData.isBlank(),
                "equipped tool lost its collected durability or component data");

        ItemStack bow = new ItemStack(Items.BOW);
        bow.setDamageValue(51);
        require(profile.addStack(bow) == 1, "rich inventory rejected the second test stack");
        require(!profile.richInventory.isEmpty(), "unequipped rich item did not remain in inventory");

        ItemStack namedHelmet = new ItemStack(Items.DIAMOND_HELMET);
        namedHelmet.set(DataComponents.CUSTOM_NAME, Component.literal("Field-tested helmet"));
        require(profile.addStack(namedHelmet) == 1, "rich inventory rejected a named armor piece");
        require(dev.shuterok.smartplayers.sim.NpcArmorCrafting.craftBestArmor(profile),
                "NPC did not equip its collected diamond helmet");
        require("minecraft:diamond_helmet".equals(profile.helmet)
                        && !profile.helmetData.isBlank(),
                "equipped helmet lost its full ItemStack component payload");
        ItemStack equippedHelmet = dev.shuterok.smartplayers.sim.NpcArmorCrafting.equippedStack(profile, "helmet", level.registryAccess());
        require(!equippedHelmet.isEmpty()
                        && equippedHelmet.has(DataComponents.CUSTOM_NAME)
                        && "Field-tested helmet".equals(equippedHelmet.get(DataComponents.CUSTOM_NAME).getString()),
                "equipped armor did not retain its custom name component");

        profile.structureSites.put("gametest_fixture", "true");
        data.profiles.put(profile.uuid, profile);
        data.markNpcDead(profile.uuid, "combat");
        require(profile.richInventory.isEmpty(), "death did not detach the old-life rich inventory");
        require(profile.pendingDeathInventoryStacks.size() == 1,
                "death did not queue the remaining old-life ItemStack");
        require(profile.pendingDeathInventoryStacks.getFirst().toItemStack().getDamageValue() == 51,
                "death queue lost the remaining ItemStack durability");
        require(!profile.pendingDeathToolData.isBlank()
                        && new dev.shuterok.smartplayers.data.NpcStoredStack(profile.pendingDeathTool, 1,
                                profile.pendingDeathToolData).toItemStack(level.registryAccess()).getDamageValue() == 137,
                "death queue lost the equipped tool durability or components");
        require("minecraft:diamond_helmet".equals(profile.pendingDeathHelmet)
                        && !profile.pendingDeathHelmetData.isBlank(),
                "death queue lost the worn helmet component payload");
        ItemStack queuedHelmet = new dev.shuterok.smartplayers.data.NpcStoredStack(
                profile.pendingDeathHelmet, 1, profile.pendingDeathHelmetData,
                profile.pendingDeathHelmetDamage).toItemStack(level.registryAccess());
        require(!queuedHelmet.isEmpty() && queuedHelmet.has(DataComponents.CUSTOM_NAME)
                        && "Field-tested helmet".equals(queuedHelmet.get(DataComponents.CUSTOM_NAME).getString()),
                "death queue dropped or altered the worn helmet custom name");

        var encoded = SmartPlayersSavedData.CODEC.encodeStart(JsonOps.INSTANCE, data).result()
                .orElseThrow(() -> new IllegalStateException("rich inventory save encoding failed"));
        SmartPlayersSavedData restored = SmartPlayersSavedData.CODEC.parse(JsonOps.INSTANCE, encoded).result()
                .orElseThrow(() -> new IllegalStateException("rich inventory save decoding failed"));
        NpcProfile restoredProfile = restored.profile(profile.uuid);
        require(restoredProfile != null && restoredProfile.pendingDeathInventoryStacks.size() == 1,
                "rich death queue was not persisted");
        require(restoredProfile.pendingDeathInventoryStacks.getFirst().toItemStack().getDamageValue() == 51,
                "save/load round trip lost the damageable ItemStack data");
        require(new dev.shuterok.smartplayers.data.NpcStoredStack(restoredProfile.pendingDeathTool, 1,
                restoredProfile.pendingDeathToolData).toItemStack(level.registryAccess()).getDamageValue() == 137,
                "save/load round trip lost equipped tool component data");
        ItemStack restoredHelmet = new dev.shuterok.smartplayers.data.NpcStoredStack(
                restoredProfile.pendingDeathHelmet, 1, restoredProfile.pendingDeathHelmetData,
                restoredProfile.pendingDeathHelmetDamage).toItemStack(level.registryAccess());
        require(!restoredHelmet.isEmpty() && restoredHelmet.has(DataComponents.CUSTOM_NAME)
                        && "Field-tested helmet".equals(restoredHelmet.get(DataComponents.CUSTOM_NAME).getString()),
                "save/load round trip lost the worn helmet component payload");

        data.profiles.remove(profile.uuid);
        data.changed();
        helper.succeed();
    }

    private static void verifyLiveStarterHomeProgression(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos templateCenter = helper.absolutePos(BlockPos.ZERO);
        int plotY = Integer.MIN_VALUE;
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                plotY = Math.max(plotY, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        templateCenter.getX() + dx, templateCenter.getZ() + dz));
            }
        }
        BlockPos floor = new BlockPos(templateCenter.getX(), plotY, templateCenter.getZ());
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                level.setBlock(floor.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        WorldBorder border = level.getWorldBorder();
        double oldCenterX = border.getCenterX();
        double oldCenterZ = border.getCenterZ();
        double oldSize = border.getSize();
        UUID uuid = UUID.randomUUID();
        NpcProfile profile = new NpcProfile(uuid.toString(), "Visible Builder", -1,
                floor.getX(), floor.getY() + 1, floor.getZ());
        profile.profession = "builder";
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.structureSites.put("gametest_fixture", "true");
        profile.addItem("minecraft:oak_log", 14);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create visible progression-test NPC");
        npc.setUUID(uuid);
        npc.initializeProfile(profile.name, profile.groupId);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.snapTo(floor.getX() + 0.5D, floor.getY() + 1.0D, floor.getZ() + 0.5D, 0.0F, 0.0F);
        data.profiles.put(profile.uuid, profile);

        try {
            border.setCenter(floor.getX(), floor.getZ());
            border.setSize(1000.0D);
            require(level.addFreshEntity(npc), "server rejected visible progression-test NPC");
            LiveNpcBrain.tick(npc);

            require("starter_home".equals(profile.activeTask),
                    "loaded NPC did not select the first-home task; activeTask=" + profile.activeTask
                            + ", lastAction=" + profile.lastAction);
            require(NpcHouseBuilder.isConstructing(profile),
                    "loaded NPC did not begin a real block-by-block starter-home construction; lastAction="
                            + profile.lastAction);
            require(!profile.virtualHomePending,
                    "visible NPC incorrectly used the off-screen virtual-home shortcut");
            require(profile.totalLogs() == 0,
                    "starter-home materials were not reserved from the NPC inventory");
        } finally {
            npc.discard();
            data.profiles.remove(profile.uuid);
            border.setCenter(oldCenterX, oldCenterZ);
            border.setSize(oldSize);
        }
        helper.succeed();
    }

    /**
     * Full autonomous field test: the NPC receives ordinary starter materials, then
     * the GameTest server advances it naturally. No direct LiveNpcBrain.tick calls,
     * teleports after spawn, or direct construction calls are allowed in this scenario.
     * It must choose the starter-home objective, walk to its work position, and place
     * the actual block blueprint before the test succeeds.
     */
    private static void verifyLiveAutonomousHomeBuild(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos ground = new BlockPos(600, 200, -600);
        int[] forcedChunks = forceGameTestArea(level, ground);

        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                level.setBlock(ground.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
                for (int dy = 1; dy <= 14; dy++) {
                    level.setBlock(ground.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        UUID uuid = UUID.randomUUID();
        NpcProfile profile = new NpcProfile(uuid.toString(), "Autonomous Builder Soak", -1,
                ground.getX(), ground.getY() + 1, ground.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "builder";
        profile.alive = true;
        profile.health = 20;
        profile.hunger = 100;
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.homeX = ground.getX();
        profile.homeY = ground.getY();
        profile.homeZ = ground.getZ();
        profile.foodClockInitialized = true;
        profile.lastFoodTick = level.getGameTime();
        profile.addItem("minecraft:oak_log", 14);
        profile.addItem("minecraft:bread", 8);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create autonomous home-build NPC");
        npc.setUUID(uuid);
        npc.initializeProfile(profile.name, profile.groupId);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.snapTo(ground.getX() + 0.5D, ground.getY() + 1.0D,
                ground.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        data.profiles.put(profile.uuid, profile);
        data.changed();
        require(level.addFreshEntity(npc), "server rejected autonomous home-build NPC");

        long startTick = level.getGameTime();
        double startX = ground.getX() + 0.5D;
        double startY = ground.getY() + 1.0D;
        double startZ = ground.getZ() + 0.5D;
        double[] furthestDistanceSquared = {0.0D};
        Set<String> observedActions = new HashSet<>();
        helper.runAfterDelay(20, () -> pollLiveAutonomousHomeBuild(
                helper, level, data, npc, profile, ground, startTick,
                startX, startY, startZ, furthestDistanceSquared, observedActions, forcedChunks));
    }

    private static void pollLiveAutonomousHomeBuild(
            GameTestHelper helper, ServerLevel level, SmartPlayersSavedData data,
            SmartPlayerEntity npc, NpcProfile profile, BlockPos startGround,
            long startTick, double startX, double startY, double startZ,
            double[] furthestDistanceSquared, Set<String> observedActions, int[] forcedChunks) {
        if (profile.lastAction != null && !profile.lastAction.isBlank()) {
            observedActions.add(profile.lastAction);
        }
        furthestDistanceSquared[0] = Math.max(furthestDistanceSquared[0],
                npc.position().distanceToSqr(startX, startY, startZ));

        if (!npc.isAlive() || npc.isRemoved() || !profile.alive) {
            String diagnostic = "autonomous builder died or was removed; tick="
                    + level.getGameTime() + ", health=" + npc.getHealth()
                    + ", profileHealth=" + profile.health + ", hunger=" + profile.hunger
                    + ", task=" + profile.activeTask + ", action=" + profile.lastAction
                    + ", inventory=" + profile.inventory;
            npc.discard();
            data.profiles.remove(profile.uuid);
            data.changed();
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException(diagnostic);
        }

        if (profile.homeBuilt && profile.homeTier >= 1 && !profile.virtualHomePending
                && !NpcConstructionManager.active(profile)) {
            try {
                int placedStructureBlocks = 0;
                BlockPos home = new BlockPos(profile.homeX, profile.homeY, profile.homeZ);
                for (int dx = -4; dx <= 4; dx++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        for (int dy = 0; dy <= 10; dy++) {
                            BlockState state = level.getBlockState(home.offset(dx, dy, dz));
                            if (!state.isAir() && !state.is(Blocks.STONE)) placedStructureBlocks++;
                        }
                    }
                }
                require(profile.homeTier == 1,
                        "autonomous NPC skipped or misreported its first home tier: " + profile.homeTier);
                require(placedStructureBlocks >= 40,
                        "NPC marked a starter home complete without placing a real block structure; blocks="
                                + placedStructureBlocks + ", home=" + home
                                + ", actions=" + observedActions + ", lastAction=" + profile.lastAction);
                require(furthestDistanceSquared[0] >= 4.0D,
                        "NPC completed the home objective without physically walking at least two blocks "
                                + "from its spawn point to the construction work position; furthestDistanceSquared="
                                + furthestDistanceSquared[0]);
                require(observedActions.size() >= 3,
                        "NPC did not progress through distinct autonomous work phases; actions="
                                + observedActions + ", lastAction=" + profile.lastAction);
            } finally {
                npc.discard();
                data.profiles.remove(profile.uuid);
                data.changed();
                releaseGameTestArea(level, forcedChunks);
            }
            helper.succeed();
            return;
        }

        long elapsed = level.getGameTime() - startTick;
        if (elapsed >= 5_200L) {
            String diagnostic = "NPC did not autonomously finish a real starter home within "
                    + elapsed + " server ticks; position=" + npc.position()
                    + ", task=" + profile.activeTask
                    + ", taskSince=" + profile.activeTaskSince
                    + ", taskDeadline=" + profile.activeTaskDeadline
                    + ", taskFailures=" + profile.taskFailures
                    + ", strategicGoal=" + profile.strategicGoal
                    + ", constructionType=" + profile.constructionType
                    + ", constructionPhase=" + profile.constructionPhase
                    + ", constructionProgress=" + profile.constructionProgress + "/"
                    + NpcConstructionManager.plannedBlockCount(profile)
                    + ", action=" + profile.lastAction
                    + ", actionsSeen=" + observedActions
                    + ", distanceFromStartSquared=" + furthestDistanceSquared[0]
                    + ", hunger=" + profile.hunger
                    + ", health=" + profile.health
                    + ", inventory=" + profile.inventory
                    + ", homeBuilt=" + profile.homeBuilt
                    + ", virtualHomePending=" + profile.virtualHomePending;
            npc.discard();
            data.profiles.remove(profile.uuid);
            data.changed();
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException(diagnostic);
        }

        helper.runAfterDelay(20, () -> pollLiveAutonomousHomeBuild(
                helper, level, data, npc, profile, startGround, startTick,
                startX, startY, startZ, furthestDistanceSquared, observedActions, forcedChunks));
    }

    private static void verifyHouseBuilder(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos templateCenter = helper.absolutePos(BlockPos.ZERO);
        int plotY = Integer.MIN_VALUE;
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                plotY = Math.max(plotY, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        templateCenter.getX() + dx, templateCenter.getZ() + dz));
            }
        }
        BlockPos center = new BlockPos(templateCenter.getX(), plotY, templateCenter.getZ());
        for (int dx = -5; dx <= 5; dx++) {
            for (int dz = -5; dz <= 5; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        NpcProfile profile = new NpcProfile(
                "00000000-0000-0000-0000-000000000777", "House Builder", -1,
                center.getX(), center.getY() + 1, center.getZ());
        profile.profession = "builder";
        profile.addItem("minecraft:oak_log", 14);
        require(NpcHouseBuilder.nextAffordableTier(profile) == 1,
                "14 real logs should afford a starter hut");

        WorldBorder border = level.getWorldBorder();
        double oldCenterX = border.getCenterX();
        double oldCenterZ = border.getCenterZ();
        double oldSize = border.getSize();
        boolean started;
        try {
            border.setCenter(center.getX(), center.getZ());
            border.setSize(1000.0D);
            started = NpcHouseBuilder.buildNextLive(level, center.above(), profile);
            require(started && NpcHouseBuilder.isConstructing(profile),
                    "NPC did not start a persistent house construction");
            BlockPos site = NpcConstructionManager.site(profile);
            require(level.getBlockState(site).is(Blocks.STONE),
                    "house foundation replaced natural ground before the NPC began work");
            int maximumProgress = 0;
            for (int tick = 0; tick < 320 && NpcHouseBuilder.isConstructing(profile); tick++) {
                int before = profile.constructionProgress;
                NpcHouseBuilder.buildNextLive(level, center.above(), profile);
                maximumProgress = Math.max(maximumProgress, profile.constructionProgress);
                require(profile.constructionProgress - before <= 1,
                        "house placed more than three blueprint blocks in one work tick");
            }
            require(maximumProgress > 3, "house construction cursor did not advance");
        } finally {
            border.setCenter(oldCenterX, oldCenterZ);
            border.setSize(oldSize);
        }

        require(!NpcHouseBuilder.isConstructing(profile),
                "starter hut did not finish within the bounded work loop");
        require(profile.homeTier == 1 && profile.homeBuilt && !profile.virtualHomePending,
                "starter-hut progression was not committed to the profile");
        require(profile.totalLogs() == 0, "starter hut did not consume its material budget");
        String woodStyle = profile.homeStyle == null || profile.homeStyle.isBlank()
                ? "oak" : profile.homeStyle;
        Block expectedPlanks = BuiltInRegistries.BLOCK.getValue(
                Identifier.parse("minecraft:" + woodStyle + "_planks"));
        Block expectedLog = BuiltInRegistries.BLOCK.getValue(Identifier.parse(
                "minecraft:" + woodStyle + (woodStyle.equals("crimson") || woodStyle.equals("warped")
                        ? "_stem" : "_log")));
        Block expectedDoor = BuiltInRegistries.BLOCK.getValue(
                Identifier.parse("minecraft:" + woodStyle + "_door"));
        NpcHouseArchitecture.Style architecture = NpcHouseArchitecture.byId(profile.homeArchitecture);
        require(level.getBlockState(new BlockPos(profile.homeX, profile.homeY,
                        profile.homeZ)).is(expectedPlanks),
                "house interior floor was not placed in its saved wood palette");
        require(level.getBlockState(new BlockPos(profile.homeX, profile.homeY + 1,
                        profile.homeZ + 2)).is(expectedDoor),
                "starter hut is missing its biome-palette entrance door: " + profile.homeStyle);

        if (architecture.roof() == NpcHouseArchitecture.Roof.FLAT_PARAPET) {
            Block roofMaterial = architecture.roofBlock().isBlank() ? expectedPlanks
                    : BuiltInRegistries.BLOCK.getValue(Identifier.parse(architecture.roofBlock()));
            Block parapetMaterial = BuiltInRegistries.BLOCK.getValue(
                    Identifier.parse(architecture.accentBlock()));
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockState deck = level.getBlockState(
                            new BlockPos(profile.homeX + dx, profile.homeY + 3, profile.homeZ + dz));
                    require(deck.is(roofMaterial),
                            "flat roof deck/eave has a hole or wrong block at x=" + dx + ", z=" + dz
                                    + ", state=" + deck + ", architecture=" + architecture.id());
                    boolean edge = Math.abs(dx) == 3 || Math.abs(dz) == 3;
                    BlockState parapet = level.getBlockState(
                            new BlockPos(profile.homeX + dx, profile.homeY + 4, profile.homeZ + dz));
                    require(edge ? parapet.is(parapetMaterial) : parapet.isAir(),
                            "flat roof parapet is incomplete or protrudes inside at x=" + dx
                                    + ", z=" + dz + ", state=" + parapet);
                }
            }
        } else {
            // Check every roof cell and both triangular gable faces, not one sample block.
            for (int roofZ = -2; roofZ <= 2; roofZ++) {
                int roofY = profile.homeY + 3 + 2 - Math.abs(roofZ);
                for (int roofX = -2; roofX <= 2; roofX++) {
                    BlockState roofCell = level.getBlockState(
                            new BlockPos(profile.homeX + roofX, roofY, profile.homeZ + roofZ));
                    require(!roofCell.isAir(),
                            "starter hut has a roof hole at local x=" + roofX
                                    + ", z=" + roofZ + ", y=" + roofY);
                    if (roofZ < 0) {
                        require(roofCell.is(BuiltInRegistries.BLOCK.getValue(
                                        Identifier.parse("minecraft:" + woodStyle + "_stairs")))
                                        && roofCell.getValue(net.minecraft.world.level.block.StairBlock.FACING)
                                                == net.minecraft.core.Direction.SOUTH,
                                "north roof slope must face uphill toward the south ridge; state=" + roofCell);
                    } else if (roofZ > 0) {
                        require(roofCell.is(BuiltInRegistries.BLOCK.getValue(
                                        Identifier.parse("minecraft:" + woodStyle + "_stairs")))
                                        && roofCell.getValue(net.minecraft.world.level.block.StairBlock.FACING)
                                                == net.minecraft.core.Direction.NORTH,
                                "south roof slope must face uphill toward the north ridge; state=" + roofCell);
                    } else {
                        require(roofCell.is(expectedPlanks),
                                "roof ridge must be a solid block of the saved timber palette");
                    }
                }
            }
            for (int endX : new int[]{-2, 2}) {
                for (int roofZ = -2; roofZ <= 2; roofZ++) {
                    int roofY = profile.homeY + 3 + 2 - Math.abs(roofZ);
                    for (int roofYCheck = profile.homeY + 3; roofYCheck < roofY; roofYCheck++) {
                        require(!level.getBlockState(new BlockPos(profile.homeX + endX,
                                        roofYCheck, profile.homeZ + roofZ)).isAir(),
                                "starter hut has an open gable at local x=" + endX
                                        + ", z=" + roofZ + ", y=" + roofYCheck);
                    }
                }
            }
            BlockState eave = level.getBlockState(
                    new BlockPos(profile.homeX + 3, profile.homeY + 3, profile.homeZ + 3));
            require(eave.is(BuiltInRegistries.BLOCK.getValue(
                            Identifier.parse("minecraft:" + woodStyle + "_stairs"))),
                    "starter hut is missing its continuous corner roof overhang: " + eave);
        }
        require(level.getBlockState(new BlockPos(profile.homeX + 2, profile.homeY + 1,
                        profile.homeZ)).is(expectedLog)
                        || level.getBlockState(new BlockPos(profile.homeX + 2, profile.homeY + 1,
                                profile.homeZ)).is(expectedPlanks),
                "starter hut is missing an exterior wall/corner support");
        helper.succeed();
    }

    /**
     * Builds real biome-specific houses and a facility in a loaded NeoForge world.
     * This guards against missing registry blocks, roof gaps, wrong stair directions,
     * and accidentally blocked entrances in the actual placement pipeline.
     */
    private static void verifyBiomeHouseArchitecture(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos first = new BlockPos(-700, 64, 700);
        String[][] cases = {
                {"minecraft:plains", "oak", "1"},
                {"minecraft:desert", "oak", "2"},
                {"minecraft:badlands", "oak", "3"},
                {"minecraft:old_growth_pine_taiga", "spruce", "2"},
                {"minecraft:mangrove_swamp", "mangrove", "3"},
                {"minecraft:cherry_grove", "cherry", "4"}
        };

        int minChunkX = (first.getX() - 10) >> 4;
        int maxChunkX = (first.getX() + 14 * (cases.length - 1) + 10) >> 4;
        int minChunkZ = (first.getZ() - 10) >> 4;
        int maxChunkZ = (first.getZ() + 46) >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        level.getChunkAt(first);

        try {
            for (int index = 0; index < cases.length; index++) {
                int centerX = first.getX() + index * 14;
                BlockPos site = new BlockPos(centerX, first.getY(), first.getZ());
                String biome = cases[index][0];
                String wood = cases[index][1];
                int tier = Integer.parseInt(cases[index][2]);
                int radius = switch (tier) { case 1 -> 2; case 2 -> 3; case 3 -> 4; default -> 5; };
                int wallHeight = switch (tier) { case 1, 2 -> 2; case 3 -> 3; default -> 4; };
                prepareConstructionPlot(level, site, radius + 1, 18);

                NpcHouseArchitecture.Style style = NpcHouseArchitecture.forBiome(biome);
                NpcProfile profile = new NpcProfile(
                        "00000000-0000-0000-0000-0000000008" + (10 + index),
                        "Biome Builder " + index, -1, centerX, site.getY() + 1, site.getZ());
                profile.homeArchitecture = style.id();

                NpcConstructionManager.begin(profile, NpcConstructionManager.HOUSE,
                        Integer.toString(tier), site, tier, wood, "cobblestone", true);
                boolean completed = false;
                for (int tick = 0; tick < 600 && !completed; tick++) {
                    completed = NpcConstructionManager.advance(level, profile);
                }
                require(completed,
                        "biome house did not finish: biome=" + biome + ", architecture=" + style.id()
                                + ", phase=" + profile.constructionPhase
                                + ", progress=" + profile.constructionProgress
                                + ", action=" + profile.lastAction);

                Block expectedDoor = BuiltInRegistries.BLOCK.getValue(
                        Identifier.parse("minecraft:" + wood + "_door"));
                require(level.getBlockState(site.offset(0, 1, radius)).is(expectedDoor)
                                && level.getBlockState(site.offset(0, 2, radius)).is(expectedDoor),
                        "biome house entrance is missing or incomplete: " + style.id()
                                + ", expected=" + expectedDoor
                                + ", actual=" + level.getBlockState(site.offset(0, 1, radius)));
                if (tier >= 2) {
                    require(level.getBlockState(site.offset(0, wallHeight + 1, radius + 1)).is(Blocks.OAK_PLANKS)
                                    || level.getBlockState(site.offset(0, wallHeight + 1, radius + 1))
                                            .is(BuiltInRegistries.BLOCK.getValue(Identifier.parse(
                                                    "minecraft:" + wood + "_planks"))),
                            "porch canopy is missing above the entrance: " + style.id());
                    require(level.getBlockState(site.offset(0, 1, radius + 1)).isAir()
                                    && level.getBlockState(site.offset(0, 2, radius + 1)).isAir(),
                            "porch blocks the NPC's two-block-tall entrance path: " + style.id());
                }

                Block expectedWindow = BuiltInRegistries.BLOCK.getValue(
                        Identifier.parse(style.windowPane()));
                require(!expectedWindow.defaultBlockState().isAir()
                                && level.getBlockState(site.offset(radius, 2, 0)).is(expectedWindow),
                        "biome house is missing its themed glass window: " + style.id()
                                + ", expected=" + style.windowPane()
                                + ", actual=" + level.getBlockState(site.offset(radius, 2, 0)));

                if (style.roof() == NpcHouseArchitecture.Roof.FLAT_PARAPET) {
                    String roofId = style.roofBlock().isBlank()
                            ? "minecraft:" + wood + "_planks" : style.roofBlock();
                    Block expectedRoof = BuiltInRegistries.BLOCK.getValue(Identifier.parse(roofId));
                    Block expectedAccent = BuiltInRegistries.BLOCK.getValue(Identifier.parse(style.accentBlock()));
                    require(!expectedRoof.defaultBlockState().isAir()
                                    && level.getBlockState(site.offset(0, wallHeight + 1, 0)).is(expectedRoof),
                            "flat roof deck is missing its biome material: " + style.id()
                                    + ", expected=" + roofId
                                    + ", actual=" + level.getBlockState(site.offset(0, wallHeight + 1, 0)));
                    require(!expectedAccent.defaultBlockState().isAir()
                                    && level.getBlockState(site.offset(radius + 1, wallHeight + 2, 0)).is(expectedAccent),
                            "flat roof parapet is incomplete: " + style.id());
                    require(level.getBlockState(site.offset(radius + 1, wallHeight + 1, radius + 1))
                                    .is(expectedRoof),
                            "flat roof is missing its corner eave: " + style.id());
                } else {
                    Block expectedStairs = BuiltInRegistries.BLOCK.getValue(
                            Identifier.parse("minecraft:" + wood + "_stairs"));
                    int slopeZ = -2;
                    int slopeY = wallHeight + 1 + radius - Math.abs(slopeZ);
                    BlockState northSlope = level.getBlockState(site.offset(0, slopeY, slopeZ));
                    require(!expectedStairs.defaultBlockState().isAir()
                                    && northSlope.is(expectedStairs)
                                    && northSlope.getValue(net.minecraft.world.level.block.StairBlock.FACING)
                                            == net.minecraft.core.Direction.SOUTH,
                            "pitched roof stair faces away from the ridge: " + style.id()
                                    + ", tier=" + tier + ", state=" + northSlope);
                    BlockState eave = level.getBlockState(site.offset(radius + 1, wallHeight + 1, radius + 1));
                    require(eave.is(expectedStairs),
                            "pitched roof is missing its continuous corner overhang: " + style.id()
                                    + ", tier=" + tier + ", state=" + eave);
                    require(!level.getBlockState(site.offset(radius, wallHeight + 1, 0)).isAir(),
                            "pitched roof gable end is open: " + style.id());
                }
            }

            // A profession building uses the same saved architectural palette as its home.
            BlockPos facilitySite = first.offset(0, 0, 30);
            prepareConstructionPlot(level, facilitySite, 5, 12);
            NpcProfile facility = new NpcProfile(
                    "00000000-0000-0000-0000-000000000899", "Desert Facility", -1,
                    facilitySite.getX(), facilitySite.getY() + 1, facilitySite.getZ());
            facility.homeBuilt = true;
            facility.homeArchitecture = "desert_compound";
            NpcConstructionManager.begin(facility, NpcConstructionManager.FACILITY,
                    "warehouse", facilitySite, 0, "oak", "cobblestone", false);
            boolean facilityCompleted = false;
            for (int tick = 0; tick < 600 && !facilityCompleted; tick++) {
                facilityCompleted = NpcConstructionManager.advance(level, facility);
            }
            require(facilityCompleted, "biome-styled warehouse did not complete");
            require(level.getBlockState(facilitySite.offset(0, 4, 0)).is(Blocks.SANDSTONE),
                    "facility ignored the home architecture and built a timber gable roof");
            require(level.getBlockState(facilitySite.offset(-1, 1, -1)).is(Blocks.CHEST),
                    "warehouse lost its real storage block while using the biome roof");

            helper.succeed();
        } finally {
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    level.setChunkForced(cx, cz, false);
                }
            }
        }
    }

    private static void prepareConstructionPlot(ServerLevel level, BlockPos site,
                                                 int groundRadius, int clearHeight) {
        for (int dx = -groundRadius; dx <= groundRadius; dx++) {
            for (int dz = -groundRadius; dz <= groundRadius; dz++) {
                BlockPos ground = site.offset(dx, 0, dz);
                require(level.hasChunkAt(ground),
                        "biome construction test plot is not naturally loaded: " + ground);
                level.setBlock(ground, Blocks.STONE.defaultBlockState(), 3);
                for (int dy = 1; dy <= clearHeight; dy++) {
                    level.setBlock(site.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void verifyHomeFurnishing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Keep the entire footprint away from chunk edges so the furnishing test measures
        // placement behavior, not an intentionally unloaded neighboring chunk.
        BlockPos base = helper.absolutePos(BlockPos.ZERO).offset(8, 0, 8);
        require(level.hasChunkAt(base), "furnishing test base chunk is not loaded: " + base);

        // A 5x5 starter-home shell with a clear 3x3 interior and a real floor.
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                if (Math.abs(dx) == 2 || Math.abs(dz) == 2) {
                    if (!(dx == 0 && dz == 2)) {
                        level.setBlock(base.offset(dx, 1, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                        level.setBlock(base.offset(dx, 2, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    }
                }
            }
        }

        NpcProfile profile = new NpcProfile(
                "00000000-0000-0000-0000-000000000782", "Furnishing NPC", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.homeBuilt = true;
        profile.homeTier = 1;
        profile.homeX = base.getX();
        profile.homeY = base.getY();
        profile.homeZ = base.getZ();
        profile.addItem("minecraft:white_bed", 1);
        profile.addItem("minecraft:chest", 1);
        profile.addItem("minecraft:crafting_table", 1);
        profile.addItem("minecraft:furnace", 1);
        profile.addItem("minecraft:torch", 1);

        BlockPos bedFoot = base.offset(-1, 1, -1);
        BlockPos bedHead = base.offset(0, 1, -1);
        require(profile.homeBuilt && !profile.virtualHomePending
                        && !NpcConstructionManager.active(profile),
                "profile cannot be furnished: homeBuilt=" + profile.homeBuilt
                        + ", virtualPending=" + profile.virtualHomePending
                        + ", constructionType=" + profile.constructionType);
        require(profile.countItem("minecraft:white_bed") == 1,
                "white bed item missing before placement: " + profile.inventory);
        require(level.hasChunkAt(bedFoot) && level.hasChunkAt(bedHead)
                        && level.getBlockState(bedFoot).isAir()
                        && level.getBlockState(bedHead).isAir(),
                "bed cells unavailable: footLoaded=" + level.hasChunkAt(bedFoot)
                        + ", headLoaded=" + level.hasChunkAt(bedHead)
                        + ", footState=" + level.getBlockState(bedFoot)
                        + ", headState=" + level.getBlockState(bedHead));

        for (int i = 0; i < 5; i++) {
            require(NpcHomeFurnishing.placeNext(level, profile),
                    "home furnishing did not place item " + (i + 1)
                            + "; lastAction=" + profile.lastAction
                            + "; whiteBed=" + profile.countItem("minecraft:white_bed")
                            + "; bedBlock=" + BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:white_bed"))
                            + "; bedCells=" + level.getBlockState(bedFoot) + "/" + level.getBlockState(bedHead)
                            + "; structureSites=" + profile.structureSites
                            + "; base=" + base
                            + "; home=" + profile.homeBuilt + "/" + profile.virtualHomePending
                            + "; construction=" + profile.constructionType);
        }

        var whiteBed = BuiltInRegistries.BLOCK.getValue(Identifier.parse("minecraft:white_bed"));
        require(level.getBlockState(base.offset(-1, 1, -1)).is(whiteBed),
                "NPC home is missing its bed foot");
        require(level.getBlockState(base.offset(0, 1, -1)).is(whiteBed),
                "NPC home is missing its bed head");
        require(level.getBlockState(base.offset(1, 1, -1)).is(Blocks.CHEST),
                "NPC home is missing its chest");
        require(level.getBlockState(base.offset(1, 1, 1)).is(Blocks.CRAFTING_TABLE),
                "NPC home is missing its crafting table");
        require(level.getBlockState(base.offset(-1, 1, 1)).is(Blocks.FURNACE),
                "NPC home is missing its furnace");
        require(level.getBlockState(base.offset(0, 1, 0)).is(Blocks.TORCH),
                "NPC home is missing its light source");
        require(profile.homeFurnished,
                "homeFurnished was not committed after every furnishing block was placed");
        require(profile.inventory.isEmpty(), "prepared furniture was not consumed from the NPC inventory");
        helper.succeed();
    }

    private static void verifyNpcShearing(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos floor = helper.absolutePos(BlockPos.ZERO);
        level.setBlock(floor, Blocks.STONE.defaultBlockState(), 3);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create NPC for sheep shearing test");
        npc.initializeProfile("Shearing NPC", -1);
        npc.snapTo(floor.getX() + 0.5D, floor.getY() + 1.0D,
                floor.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setSmartPlayersEquipmentInitialized(true);
        require(level.addFreshEntity(npc), "server rejected sheep-shearing NPC");

        net.minecraft.world.entity.EntityType<?> sheepType = BuiltInRegistries.ENTITY_TYPE.getValue(
                Identifier.parse("minecraft:sheep"));
        Sheep sheep = sheepType.create(level, EntitySpawnReason.EVENT) instanceof Sheep created
                ? created : null;
        require(sheep != null, "could not create a real sheep for shearing test");
        sheep.snapTo(floor.getX() + 1.5D, floor.getY() + 1.0D,
                floor.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(sheep), "server rejected sheep for shearing test");

        NpcProfile profile = new NpcProfile(
                "00000000-0000-0000-0000-000000000783", "Shearing NPC", -1,
                floor.getX(), floor.getY() + 1, floor.getZ());
        profile.homeBuilt = true;
        profile.homeTier = 1;
        profile.homeX = floor.getX();
        profile.homeY = floor.getY();
        profile.homeZ = floor.getZ();
        profile.addItem("minecraft:iron_ingot", 2);

        require(NpcHomeFurnishing.needsWool(profile),
                "shearing precondition failed: NPC does not need wool; homeBuilt=" + profile.homeBuilt
                        + ", homeFurnished=" + profile.homeFurnished
                        + ", virtualHomePending=" + profile.virtualHomePending
                        + ", homeStructures=" + profile.structureSites);
        require(!NpcConstructionManager.active(profile),
                "shearing precondition failed: unrelated construction job remained active");
        require(sheep.readyForShearing(), "shearing precondition failed: sheep is not ready");
        require(profile.countItem("minecraft:shears") > 0
                        || profile.countItem("minecraft:iron_ingot") >= 2,
                "shearing precondition failed: NPC cannot craft shears");
        boolean startedShearing = NpcShearingTask.tick(level, npc, profile);
        require(startedShearing,
                "NPC did not start or complete its sheep-shearing task; needsWool="
                        + NpcHomeFurnishing.needsWool(profile)
                        + ", constructionActive=" + NpcConstructionManager.active(profile)
                        + ", shears=" + profile.countItem("minecraft:shears")
                        + ", iron=" + profile.countItem("minecraft:iron_ingot")
                        + ", sheepReady=" + sheep.readyForShearing()
                        + ", distance=" + npc.distanceToSqr(sheep)
                        + ", action=" + profile.lastAction);
        require(!sheep.readyForShearing(), "sheep was not marked as sheared");
        require(profile.countItem("minecraft:shears") == 1,
                "NPC did not craft and retain shears from two iron ingots");
        require(profile.shearsDamage == 1, "shears durability was not recorded");
        require(profile.lastAction.contains("sheared a sheep"),
                "NPC did not record the shearing action: " + profile.lastAction);
        var whiteWool = BuiltInRegistries.ITEM.getValue(Identifier.parse("minecraft:white_wool"));
        List<ItemEntity> woolDrops = level.getEntitiesOfClass(ItemEntity.class,
                npc.getBoundingBox().inflate(4.0D),
                item -> item.isAlive() && item.getItem().is(whiteWool));
        require(!woolDrops.isEmpty(), "real sheep shearing did not produce a wool ItemEntity");

        npc.discard();
        sheep.discard();
        woolDrops.forEach(item -> item.discard());
        helper.succeed();
    }

    private static void verifyNpcBargainPurchase(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile buyer = new NpcProfile(
                "00000000-0000-0000-0000-000000000784", "Bargain Miner", -1, 0, 64, 0);
        buyer.profession = "miner";
        buyer.equippedTool = "minecraft:wooden_pickaxe";
        buyer.alive = true;
        buyer.coins = 30L;
        UUID sellerId = UUID.fromString("00000000-0000-0000-0000-000000000785");
        String encodedDiamond = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE,
                new ItemStack(Items.DIAMOND)).getOrThrow().toString();
        long listingId = data.createListing(sellerId.toString(), "Player Seller", encodedDiamond, 1L);

        require("minecraft:cobblestone".equals(NpcMarketplace.nextToolIngredient(buyer)),
                "test buyer should still need cobblestone for its immediate next tool tier");
        NpcMarketplace.buyUnderpricedUsefulGoods(buyer, data);

        require(buyer.countItem("minecraft:diamond") == 1,
                "NPC ignored an underpriced diamond listing");
        require(buyer.coins == 29L, "NPC wallet was not debited by the exact bargain price");
        require(data.getBalance(sellerId) == 1L, "NPC purchase did not credit the seller");
        require(!data.auction.containsKey(listingId),
                "purchased auction listing was not removed; remaining=" + data.auction.keySet());
        require(buyer.lastAction.contains("discounted"),
                "NPC did not record a bargain purchase: " + buyer.lastAction);
        data.changed();
        helper.succeed();
    }

    private static void verifySettlementBuilder(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos templateCenter = helper.absolutePos(BlockPos.ZERO);
        int plotY = Integer.MIN_VALUE;
        for (int dx = -16; dx <= 16; dx++) {
            for (int dz = -16; dz <= 16; dz++) {
                plotY = Math.max(plotY, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        templateCenter.getX() + dx, templateCenter.getZ() + dz));
            }
        }
        BlockPos center = new BlockPos(templateCenter.getX(), plotY, templateCenter.getZ());
        for (int dx = -16; dx <= 16; dx++) {
            for (int dz = -16; dz <= 16; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        NpcProfile profile = new NpcProfile(
                "00000000-0000-0000-0000-000000000778", "Smithy Builder", -1,
                center.getX(), center.getY() + 1, center.getZ());
        profile.profession = "miner";
        profile.homeBuilt = true;
        profile.homeTier = NpcHouseBuilder.MAX_TIER;
        profile.homeX = center.getX();
        profile.homeY = center.getY();
        profile.homeZ = center.getZ();
        profile.homeStyle = "oak";
        profile.homeStoneStyle = "cobblestone";
        profile.addItem("minecraft:oak_log", 18);
        profile.addItem("minecraft:cobblestone", 40);

        WorldBorder border = level.getWorldBorder();
        double oldCenterX = border.getCenterX();
        double oldCenterZ = border.getCenterZ();
        double oldSize = border.getSize();
        try {
            border.setCenter(center.getX(), center.getZ());
            border.setSize(256.0D);
            require(NpcSettlementBuilder.buildNextLive(level, center.above(), profile),
                    "miner did not start a smithy construction");
            require(NpcSettlementBuilder.isConstructing(profile),
                    "smithy did not store an active construction cursor");
            BlockPos startedSite = NpcConstructionManager.site(profile);
            require(level.getBlockState(startedSite.offset(-1, 1, -1)).isAir(),
                    "smithy workstation appeared instantly on construction start");
            int maximumProgress = 0;
            for (int tick = 0; tick < 512 && NpcSettlementBuilder.isConstructing(profile); tick++) {
                int before = profile.constructionProgress;
                NpcSettlementBuilder.buildNextLive(level, center.above(), profile);
                maximumProgress = Math.max(maximumProgress, profile.constructionProgress);
                require(profile.constructionProgress - before <= 3,
                        "workplace placed more than one blueprint block in one work cycle");
            }
            require(maximumProgress > 3, "smithy construction cursor did not advance");
        } finally {
            border.setCenter(oldCenterX, oldCenterZ);
            border.setSize(oldSize);
        }

        require(!NpcSettlementBuilder.isConstructing(profile),
                "smithy did not finish within the bounded work loop");
        require(NpcSettlementBuilder.hasBuiltFacility(profile, "smithy"),
                "smithy build state was not committed");
        require(profile.totalLogs() == 0 && NpcHouseBuilder.totalStone(profile) == 0,
                "smithy did not consume its material budget");
        String[] parts = profile.structureSites.get("smithy").split("\\|");
        require(parts.length == 4, "smithy site coordinates were not persisted");
        BlockPos site = new BlockPos(Integer.parseInt(parts[1]),
                Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        require(level.getBlockState(site.offset(-1, 1, -1)).is(Blocks.BLAST_FURNACE),
                "smithy is missing its blast furnace");
        require(level.getBlockState(site.offset(1, 1, -1)).is(Blocks.ANVIL),
                "smithy is missing its anvil");
        require(level.getBlockState(site.offset(0, 1, -2)).is(Blocks.SMITHING_TABLE),
                "smithy construction did not place the real smithing table");
        require(level.getBlockState(site.offset(0, 1, 3)).is(Blocks.OAK_DOOR),
                "smithy is missing its entrance");
        helper.succeed();
    }

    private static void verifySiteClearingProtection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos templateCenter = helper.absolutePos(BlockPos.ZERO);
        int plotY = Integer.MIN_VALUE;
        for (int dx = -32; dx <= 32; dx++) {
            for (int dz = -32; dz <= 32; dz++) {
                plotY = Math.max(plotY, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        templateCenter.getX() + dx, templateCenter.getZ() + dz));
            }
        }
        BlockPos center = new BlockPos(templateCenter.getX(), plotY, templateCenter.getZ());
        for (int dx = -32; dx <= 32; dx++) {
            for (int dz = -32; dz <= 32; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        WorldBorder border = level.getWorldBorder();
        double oldCenterX = border.getCenterX();
        double oldCenterZ = border.getCenterZ();
        double oldSize = border.getSize();
        try {
            border.setCenter(center.getX(), center.getZ());
            border.setSize(256.0D);
            BlockPos site = NpcSettlementBuilder.previewSite(
                    level, center.getX(), center.getY() + 1, center.getZ(),
                    "workshop", 8, 26, "00000000-0000-0000-0000-000000000779");
            require(site != null, "could not find a clear initial workshop site");

            BlockPos trunk = site.above();
            BlockPos leaves = site.offset(1, 4, 0);
            level.setBlock(trunk, Blocks.OAK_LOG.defaultBlockState(), 3);
            level.setBlock(leaves, Blocks.OAK_LEAVES.defaultBlockState(), 3);
            require(NpcSettlementBuilder.previewSite(
                            level, center.getX(), center.getY() + 1, center.getZ(),
                            "workshop", 8, 26, "00000000-0000-0000-0000-000000000779").equals(site),
                    "natural tree should be a clearable site obstruction");

            NpcProfile builder = new NpcProfile(
                    "00000000-0000-0000-0000-000000000779", "Clearing Builder", -1,
                    center.getX(), center.getY() + 1, center.getZ());
            builder.profession = "builder";
            builder.homeBuilt = true;
            builder.homeTier = NpcHouseBuilder.MAX_TIER;
            builder.homeX = center.getX();
            builder.homeY = center.getY();
            builder.homeZ = center.getZ();
            builder.homeStyle = "oak";
            builder.homeStoneStyle = "cobblestone";
            builder.addItem("minecraft:oak_log", 20);
            builder.addItem("minecraft:cobblestone", 32);
            require(NpcSettlementBuilder.buildNextLive(level, center.above(), builder),
                    "builder refused a site containing only a natural tree");
            for (int tick = 0; tick < 20 && "clearing".equals(builder.constructionPhase); tick++) {
                NpcSettlementBuilder.buildNextLive(level, center.above(), builder);
            }
            require(level.getBlockState(trunk).isAir() && level.getBlockState(leaves).isAir(),
                    "builder did not clear natural tree blocks before building; phase="
                            + builder.constructionPhase + ", lastAction=" + builder.lastAction
                            + ", trunk=" + level.getBlockState(trunk) + ", leaves="
                            + level.getBlockState(leaves) + ", site=" + site
                            + ", constructionSite=" + NpcConstructionManager.site(builder));
            require("building".equals(builder.constructionPhase),
                    "builder never transitioned from clearing to block placement");

            // A player-placed chest is protected and forces site selection to move elsewhere.
            BlockPos secondSite = NpcSettlementBuilder.previewSite(
                    level, center.getX(), center.getY() + 1, center.getZ(),
                    "workshop", 8, 26, "protection-test");
            require(secondSite != null, "no second site for player-build protection test");
            BlockPos chestPos = secondSite.offset(0, 2, 0);
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            data.trackPlacedRewardBlock(level.dimension().identifier().toString(), chestPos);
            require(!NpcConstructionManager.canClearNaturalBlock(
                            level, chestPos, level.getBlockState(chestPos)),
                    "NPC clearing policy classified a player chest as natural vegetation");
            BlockPos afterProtection = NpcSettlementBuilder.previewSite(
                    level, center.getX(), center.getY() + 1, center.getZ(),
                    "workshop", 8, 24, "protection-test");
            require(afterProtection != null && !afterProtection.equals(secondSite),
                    "site finder chose to overwrite a player-placed chest");
            require(level.getBlockState(chestPos).is(Blocks.CHEST),
                    "player chest was removed during site selection");
        } finally {
            border.setCenter(oldCenterX, oldCenterZ);
            border.setSize(oldSize);
        }
        helper.succeed();
    }

    private static void verifyFarmsteadCycle(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos templateCenter = helper.absolutePos(BlockPos.ZERO);
        int plotY = Integer.MIN_VALUE;
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                plotY = Math.max(plotY, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        templateCenter.getX() + dx, templateCenter.getZ() + dz));
            }
        }
        BlockPos base = new BlockPos(templateCenter.getX(), plotY, templateCenter.getZ());
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        NpcProfile farmer = new NpcProfile(
                "00000000-0000-0000-0000-000000000780", "Farmstead Farmer", -1,
                base.getX(), base.getY() + 1, base.getZ());
        farmer.profession = "farmer";
        farmer.homeBuilt = true;
        farmer.homeTier = NpcHouseBuilder.MAX_TIER;
        farmer.homeX = base.getX();
        farmer.homeY = base.getY();
        farmer.homeZ = base.getZ();
        farmer.structureSites.put("farmstead",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
        farmer.equippedTool = "minecraft:wooden_hoe";
        farmer.addItem("minecraft:wheat_seeds", 8);

        WorldBorder farmBorder = level.getWorldBorder();
        double oldFarmCenterX = farmBorder.getCenterX();
        double oldFarmCenterZ = farmBorder.getCenterZ();
        double oldFarmSize = farmBorder.getSize();
        farmBorder.setCenter(base.getX(), base.getZ());
        farmBorder.setSize(256.0D);

        BlockPos soil = base.offset(1, 1, 0);
        BlockPos crop = soil.above();
        level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 3);
        level.setBlock(crop, Blocks.WHEAT.defaultBlockState()
                .setValue(net.minecraft.world.level.block.CropBlock.AGE, 7), 3);
        farmer.lastFarmWorkTick = level.getGameTime() - 100L;
        require(NpcFarming.workFarm(level, farmer),
                "farmer did not harvest a mature crop at its farmstead");
        require(farmer.countItem("minecraft:wheat") > 0,
                "harvested wheat was not transferred to the NPC inventory");
        require(level.getBlockState(crop).is(Blocks.WHEAT)
                        && level.getBlockState(crop).getValue(
                                net.minecraft.world.level.block.CropBlock.AGE) == 0,
                "farmer did not replant the harvested farmland");

        // A real source-water block and natural dirt are required to expand another crop tile.
        BlockPos newSoil = base.offset(6, 1, 0);
        BlockPos water = base.offset(8, 1, 0);
        level.setBlock(newSoil, Blocks.DIRT.defaultBlockState(), 3);
        level.setBlock(water, Blocks.WATER.defaultBlockState(), 3);
        farmer.lastFarmTick = level.getGameTime() - 200L;
        boolean createdPlot = NpcFarming.createFarmPlot(level, farmer);
        require(createdPlot,
                "farmer failed to prepare a new irrigated farm tile; tool=" + farmer.equippedTool
                        + ", seeds=" + farmer.countItem("minecraft:wheat_seeds")
                        + ", soil=" + level.getBlockState(newSoil)
                        + ", crop=" + level.getBlockState(newSoil.above())
                        + ", water=" + level.getBlockState(water)
                        + ", fluidSource=" + level.getFluidState(water).isSource()
                        + ", waterLoaded=" + level.hasChunkAt(water)
                        + ", irrigated=" + NpcFarming.hasNearbySourceWater(level, newSoil)
                        + ", center=" + NpcFarming.farmCenter(farmer)
                        + ", lastFarmTick=" + farmer.lastFarmTick
                        + ", now=" + level.getGameTime());
        require(level.getBlockState(newSoil).is(Blocks.FARMLAND)
                        && level.getBlockState(newSoil.above()).is(Blocks.WHEAT),
                "new farm tile was not tilled and seeded from its inventory");
        farmBorder.setCenter(oldFarmCenterX, oldFarmCenterZ);
        farmBorder.setSize(oldFarmSize);
        helper.succeed();
    }

    private static void verifySlopeExcavation(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos templateCenter = helper.absolutePos(BlockPos.ZERO);
        int plotY = Integer.MIN_VALUE;
        for (int dx = -32; dx <= 32; dx++) {
            for (int dz = -32; dz <= 32; dz++) {
                plotY = Math.max(plotY, level.getHeight(
                        net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        templateCenter.getX() + dx, templateCenter.getZ() + dz));
            }
        }
        BlockPos center = new BlockPos(templateCenter.getX(), plotY, templateCenter.getZ());
        for (int dx = -32; dx <= 32; dx++) {
            for (int dz = -32; dz <= 32; dz++) {
                level.setBlock(center.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }

        NpcProfile builder = new NpcProfile(
                "00000000-0000-0000-0000-000000000781", "Slope Builder", -1,
                center.getX(), center.getY() + 1, center.getZ());
        builder.profession = "builder";
        builder.homeBuilt = true;
        builder.homeTier = NpcHouseBuilder.MAX_TIER;
        builder.homeX = center.getX();
        builder.homeY = center.getY();
        builder.homeZ = center.getZ();
        builder.homeStyle = "oak";
        builder.homeStoneStyle = "cobblestone";
        builder.addItem("minecraft:oak_log", 20);
        builder.addItem("minecraft:cobblestone", 32);

        WorldBorder border = level.getWorldBorder();
        double oldCenterX = border.getCenterX();
        double oldCenterZ = border.getCenterZ();
        double oldSize = border.getSize();
        try {
            border.setCenter(center.getX(), center.getZ());
            border.setSize(256.0D);
            BlockPos flatCandidate = NpcSettlementBuilder.previewSite(
                    level, center.getX(), center.getY() + 1, center.getZ(),
                    "workshop", 8, 26, builder.uuid);
            require(flatCandidate != null, "could not find the initial flat construction plot");

            // Two natural terrain layers create a two-block rise inside the intended footprint.
            level.setBlock(flatCandidate.offset(0, 1, 0), Blocks.DIRT.defaultBlockState(), 3);
            level.setBlock(flatCandidate.offset(0, 2, 0), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
            BlockPos selected = NpcSettlementBuilder.previewSite(
                    level, center.getX(), center.getY() + 1, center.getZ(),
                    "workshop", 8, 26, builder.uuid);
            require(flatCandidate.equals(selected),
                    "the builder rejected a two-block natural slope instead of planning excavation");

            require(NpcSettlementBuilder.buildNextLive(level, center.above(), builder),
                    "builder did not start a slope excavation job");
            require("clearing".equals(builder.constructionPhase),
                    "slope job skipped its terrain-preparation phase");
            for (int tick = 0; tick < 20 && "clearing".equals(builder.constructionPhase); tick++) {
                NpcSettlementBuilder.buildNextLive(level, center.above(), builder);
            }
            require("building".equals(builder.constructionPhase),
                    "builder did not finish excavating the raised natural terrain; action=" + builder.lastAction);
            require(level.getBlockState(flatCandidate.offset(0, 1, 0)).isAir()
                            && level.getBlockState(flatCandidate.offset(0, 2, 0)).isAir(),
                    "builder left natural hill blocks above the levelled foundation");
            require(NpcConstructionManager.site(builder).getY() == center.getY(),
                    "foundation was not aligned to the lowest natural ground level");
        } finally {
            border.setCenter(oldCenterX, oldCenterZ);
            border.setSize(oldSize);
        }
        helper.succeed();
    }

    private static void verifyCommands(GameTestHelper helper) {
        RootCommandNode<CommandSourceStack> root = registeredCommandRoot;
        require(root != null, "RegisterCommandsEvent was not observed");
        require(root.getChild("sp") != null, "root command /sp was not registered");
        require(root.getChild("money") != null, "root command /money was not registered");
        require(root.getChild("ah") != null, "root command /ah was not registered");
        helper.succeed();
    }

    private static void verifyPersistence(GameTestHelper helper) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(helper.getLevel().getServer());
        NpcProfile profile = data.profiles.values().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("there are no NPC profiles to save"));

        profile.addItem("minecraft:oak_log", 12);
        profile.equippedTool = "minecraft:wooden_pickaxe";
        profile.equippedToolDamage = 9;
        profile.homeBuilt = true;
        profile.homeTier = 3;
        profile.homeStyle = "spruce";
        profile.homeStoneStyle = "stone_bricks";
        profile.homeArchitecture = "taiga_chalet";
        profile.constructionArchitecture = "taiga_chalet";
        profile.homeX = 120;
        profile.homeY = 64;
        profile.homeZ = -80;
        profile.treeHarvestActive = true;
        profile.treeHarvestRootX = 12;
        profile.treeHarvestRootY = 65;
        profile.treeHarvestRootZ = -9;
        profile.treeHarvestDimensionId = "minecraft:overworld";
        profile.treeHarvestLastProgressTick = 2_500L;
        profile.treeHarvestQueue.add(new BlockPos(12, 65, -9).asLong());
        profile.treeHarvestQueue.add(new BlockPos(12, 66, -9).asLong());
        profile.structureSites.put("smithy", "built|130|64|-80");
        profile.activeTask = "resource_gather";
        profile.activeTaskSince = 2_500L;
        profile.activeTaskDeadline = 3_700L;
        profile.taskCooldowns.put("food", 4_000L);
        data.resourcePools.put("minecraft:forest|0|0|wood",
                new dev.shuterok.smartplayers.data.NpcResourcePool(17, 2_000L));

        UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000123");
        data.ensureStartingBalance(playerId, 321L);
        long listingId = data.createListing(playerId.toString(), "GameTestPlayer", "minecraft:diamond", 50L);
        require(data.addMailboxItem(playerId.toString(),
                "{\"id\":\"minecraft:diamond\",\"count\":1}"),
                "mailbox rejected a valid serialized item");

        var encoded = SmartPlayersSavedData.CODEC.encodeStart(JsonOps.INSTANCE, data).result()
                .orElseThrow(() -> new IllegalStateException("SavedData codec failed to encode"));
        SmartPlayersSavedData restored = SmartPlayersSavedData.CODEC.parse(JsonOps.INSTANCE, encoded).result()
                .orElseThrow(() -> new IllegalStateException("SavedData codec failed to decode"));

        require(restored.populationCreated, "population flag was lost during save/load");
        require(restored.profiles.size() == data.profiles.size(), "NPC population changed during save/load");
        NpcProfile restoredProfile = restored.profile(profile.uuid);
        require(restoredProfile != null, "NPC profile was lost during save/load");
        require(restoredProfile.countItem("minecraft:oak_log") == 12, "NPC inventory was not persisted");
        require(restoredProfile.equippedToolDamage == 9, "tool durability was not persisted");
        require(restoredProfile.homeTier == 3 && restoredProfile.homeStyle.equals("spruce")
                        && restoredProfile.homeStoneStyle.equals("stone_bricks"),
                "NPC house progression and material palettes were not persisted");
        require("taiga_chalet".equals(restoredProfile.homeArchitecture)
                        && "taiga_chalet".equals(restoredProfile.constructionArchitecture),
                "saved home architecture or its in-progress construction snapshot was lost");
        require(restoredProfile.treeHarvestActive
                        && "minecraft:overworld".equals(restoredProfile.treeHarvestDimensionId)
                        && restoredProfile.treeHarvestRootX == 12
                        && restoredProfile.treeHarvestLastProgressTick == 2_500L
                        && restoredProfile.treeHarvestQueue.size() == 2
                        && restoredProfile.treeHarvestQueue.get(0) == new BlockPos(12, 65, -9).asLong(),
                "whole-tree harvesting session was not preserved by JSON round-trip");
        require("built|130|64|-80".equals(restoredProfile.structureSites.get("smithy")),
                "NPC settlement buildings were not preserved by JSON round-trip");
        require("resource_gather".equals(restoredProfile.activeTask)
                        && restoredProfile.activeTaskSince == 2_500L
                        && restoredProfile.taskCooldowns.get("food") == 4_000L,
                "NPC task planner state was not preserved by JSON round-trip");
        require(restored.resourcePools.containsKey("minecraft:forest|0|0|wood")
                        && restored.resourcePools.get("minecraft:forest|0|0|wood").stock == 17,
                "shared regional resource pools were not persisted");
        require(restored.getBalance(playerId) == 321L, "player wallet was not persisted");
        require(restored.auction.containsKey(listingId), "auction listing was not persisted");

        var encodedNbt = SmartPlayersSavedData.CODEC.encodeStart(NbtOps.INSTANCE, data).result()
                .orElseThrow(() -> new IllegalStateException("SavedData codec failed to encode as NBT"));
        require(encodedNbt instanceof CompoundTag,
                "SavedData must encode to a structured NBT compound, not a single UTF string");
        SmartPlayersSavedData restoredFromNbt = SmartPlayersSavedData.CODEC.parse(NbtOps.INSTANCE, encodedNbt).result()
                .orElseThrow(() -> new IllegalStateException("SavedData codec failed to decode from NBT"));
        require(restoredFromNbt.profiles.size() == data.profiles.size(),
                "NPC profiles were lost in the actual NBT codec round-trip");
        require(restoredFromNbt.profile(profile.uuid).countItem("minecraft:oak_log") == 12,
                "NPC inventory was lost in the actual NBT codec round-trip");
        require(restoredFromNbt.profile(profile.uuid).homeTier == 3
                        && restoredFromNbt.profile(profile.uuid).homeStyle.equals("spruce")
                        && restoredFromNbt.profile(profile.uuid).homeStoneStyle.equals("stone_bricks"),
                "house tier or style was lost in the actual NBT codec round-trip");
        require(restoredFromNbt.profile(profile.uuid).treeHarvestActive
                        && restoredFromNbt.profile(profile.uuid).treeHarvestQueue.size() == 2,
                "whole-tree harvesting session was lost in the actual NBT codec round-trip");
        require("built|130|64|-80".equals(
                        restoredFromNbt.profile(profile.uuid).structureSites.get("smithy")),
                "facility build state was lost in the actual NBT codec round-trip");
        require(restoredFromNbt.getBalance(playerId) == 321L,
                "wallet was lost in the actual NBT codec round-trip");
        require(restoredFromNbt.auction.containsKey(listingId),
                "auction listing was lost in the actual NBT codec round-trip");
        require(restoredFromNbt.mailboxItems(playerId.toString()).size() == 1,
                "mailbox item was lost in the actual NBT codec round-trip");

        var legacyString = net.minecraft.nbt.StringTag.valueOf(
                "{\"nextListingId\":7,\"populationCreated\":true}");
        SmartPlayersSavedData restoredLegacy = SmartPlayersSavedData.CODEC.parse(NbtOps.INSTANCE, legacyString).result()
                .orElseThrow(() -> new IllegalStateException("Legacy string save could not be decoded"));
        require(restoredLegacy.populationCreated && restoredLegacy.nextListingId == 7L,
                "legacy single-string save migration failed");
        helper.succeed();
    }

    private static void verifySimulationTicks(GameTestHelper helper) {
        helper.runAfterDelay(140, () -> {
            SmartPlayersSavedData data = SmartPlayersSavedData.get(helper.getLevel().getServer());
            long population = worldNpcProfileCount(data);
            require(population == NpcSimulation.NPC_COUNT,
                    "NPC population changed during server ticks: world=" + population
                            + ", savedProfiles=" + data.profiles.size()
                            + ", temporaryGameTestFixtures=" + gameTestFixtureCount(data));
            for (NpcProfile profile : data.profiles.values()) {
                if (isGameTestFixtureProfile(profile)) continue;
                require(profile.hunger >= 0 && profile.hunger <= 100,
                        "NPC hunger escaped the valid range: " + profile.name);
                require(profile.health >= 0.0F && profile.health <= 20.0F,
                        "NPC health escaped the valid range: " + profile.name);
            }
            helper.succeed();
        });
    }


    /**
     * Exercises the real live-brain survival path for two independent NPCs:
     * one takes starvation damage while another eats its own food and recovers.
     */
    private static void verifyLiveStarvationAndFoodRescue(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos origin = new BlockPos(900, 64, 900);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }

        for (int x = 900; x <= 908; x++) {
            for (int z = 900; z <= 904; z++) {
                level.setBlock(new BlockPos(x, 64, z), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, 65, z), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, 66, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        long initialTick = level.getGameTime();
        SmartPlayerEntity starvingNpc = createSurvivalTestNpc(
                level, data, new BlockPos(902, 65, 902), "Starving Test NPC");
        SmartPlayerEntity fedNpc = createSurvivalTestNpc(
                level, data, new BlockPos(906, 65, 902), "Fed Test NPC");
        SmartPlayerEntity woundedNpc = createSurvivalTestNpc(
                level, data, new BlockPos(908, 65, 902), "Wounded Test NPC");
        require(starvingNpc != null && fedNpc != null && woundedNpc != null,
                "could not create all live survival-test NPCs");

        NpcProfile starving = data.profile(starvingNpc.getUUID().toString());
        NpcProfile fed = data.profile(fedNpc.getUUID().toString());
        NpcProfile wounded = data.profile(woundedNpc.getUUID().toString());
        require(starving != null && fed != null && wounded != null
                        && starving != fed && fed != wounded && starving != wounded,
                "live survival-test entities did not resolve to separate profiles");
        starving.homeBuilt = true;
        starving.homeFurnished = true;
        starving.hunger = 100;
        starving.health = 10;
        starvingNpc.setHealth(10.0F);
        starving.foodClockInitialized = true;
        starving.lastFoodTick = initialTick;

        fed.homeBuilt = true;
        fed.homeFurnished = true;
        fed.hunger = 100;
        // Start healthy so the separate tactical-healing behavior cannot consume
        // this bread before the starvation-rescue assertion begins.
        fed.health = 20;
        // The entity's vanilla maximum is 24 while the persisted profile is capped at 20.
        fedNpc.setHealth(24.0F);
        fed.foodClockInitialized = true;
        fed.lastFoodTick = initialTick;
        fed.addItem("minecraft:bread", 1);

        wounded.homeBuilt = true;
        wounded.homeFurnished = true;
        wounded.hunger = 100;
        wounded.health = 20;
        woundedNpc.setHealth(24.0F);
        wounded.foodClockInitialized = true;
        wounded.lastFoodTick = initialTick;
        wounded.addItem("minecraft:cooked_beef", 2);

        // Let the world clock pass the 200-tick starvation interval before seeding lastStarvationTick.
        helper.runAfterDelay(210, () -> {
            long now = level.getGameTime();
            // Set the starvation deadline at the callback, immediately before running
            // the authoritative brain, so an earlier automatic entity tick cannot
            // consume the assertion's one-damage interval.
            starving.hunger = 0;
            starving.lastFoodTick = now;
            starving.lastStarvationTick = now - NpcSurvivalNeeds.STARVATION_INTERVAL_TICKS;
            fed.hunger = 0;
            fed.health = 10;
            fedNpc.setHealth(10.0F);
            fed.lastFoodTick = now;
            fed.lastStarvationTick = now - NpcSurvivalNeeds.STARVATION_INTERVAL_TICKS;

            LiveNpcBrain.tick(starvingNpc);
            LiveNpcBrain.tick(fedNpc);

            // A well-fed but wounded NPC uses a personal meal, then waits 32 ticks
            // before consuming another one. This is separate from starvation rescue.
            wounded.hunger = 100;
            wounded.health = 10;
            woundedNpc.setHealth(10.0F);
            wounded.lastFoodTick = now;
            wounded.lastStarvationTick = now;
            LiveNpcBrain.tick(woundedNpc);
            require(woundedNpc.getHealth() == 12.0F
                            && wounded.countItem("minecraft:cooked_beef") == 1
                            && wounded.hunger == 100,
                    "wounded satiated NPC did not use one personal meal to heal: health="
                            + woundedNpc.getHealth() + ", hunger=" + wounded.hunger
                            + ", inventory=" + wounded.inventory);
            LiveNpcBrain.tick(woundedNpc);
            require(woundedNpc.getHealth() == 12.0F
                            && wounded.countItem("minecraft:cooked_beef") == 1,
                    "wounded NPC ignored the healing-food cooldown and consumed too quickly");

            require(starvingNpc.getHealth() < 10.0F && starving.health == starvingNpc.getHealth(),
                    "live NPC did not receive and persist starvation damage: entityHealth="
                            + starvingNpc.getHealth() + ", profileHealth=" + starving.health
                            + ", hunger=" + starving.hunger
                            + ", lastStarvationTick=" + starving.lastStarvationTick);
            require(starving.hunger == 0,
                    "starving NPC hunger unexpectedly increased without food");
            require(fed.countItem("minecraft:bread") == 0 && fed.hunger > 0,
                    "fed NPC failed to consume its own bread: hunger=" + fed.hunger
                            + ", inventory=" + fed.inventory);
            require(fedNpc.getHealth() > 10.0F && fed.health == fedNpc.getHealth(),
                    "eating did not heal the live entity and sync profile health: entityHealth="
                            + fedNpc.getHealth() + ", profileHealth=" + fed.health);
            require(fed.lastStarvationTick < 0L,
                    "eating did not reset the starvation clock for the fed NPC");
            require(starving.countItem("minecraft:bread") == 0,
                    "the starving NPC consumed another NPC's private food inventory");

            helper.runAfterDelay(33, () -> {
                try {
                    LiveNpcBrain.tick(woundedNpc);
                    require(woundedNpc.getHealth() == 14.0F
                                    && wounded.countItem("minecraft:cooked_beef") == 0,
                            "wounded NPC did not resume healing after its 32-tick cooldown: health="
                                    + woundedNpc.getHealth() + ", inventory=" + wounded.inventory);
                } finally {
                    starvingNpc.discard();
                    fedNpc.discard();
                    woundedNpc.discard();
                    data.profiles.remove(starving.uuid);
                    data.profiles.remove(fed.uuid);
                    data.profiles.remove(wounded.uuid);
                    data.changed();
                    for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                        for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                            level.setChunkForced(cx, cz, false);
                        }
                    }
                }
                helper.succeed();
            });
        });
    }

    /**
     * Drives the real LivingDeathEvent path, not only SavedData.markNpcDead:
     * equipped component-bearing weapons and armor must be dropped intact.
     */
    /**
     * A live fight owns the NPC's active work cycle. Farming may resume immediately
     * after the target is gone, but must not harvest/plant or mutate the farm inventory
     * while the combat branch is running.
     */
    /**
     * Exercises the live PvP acquisition pipeline with actual NPC entities and saved clan data:
     * same-clan members must ignore each other, declared hostile clans must engage, and a
     * neutral NPC that directly targets this NPC must trigger self-defence.
     */
    private static void verifyNpcPvpRelations(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = helper.absolutePos(BlockPos.ZERO).offset(8, 0, 8);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.BEDROCK.defaultBlockState(), 3);
            }
        }

        String leaderId = "00000000-0000-0000-0000-000000000861";
        String allyId = "00000000-0000-0000-0000-000000000862";
        String enemyId = "00000000-0000-0000-0000-000000000863";
        String neutralAttackerId = "00000000-0000-0000-0000-000000000864";

        NpcProfile leaderProfile = new NpcProfile(leaderId, "PVP Leader", -1,
                base.getX(), base.getY() + 1, base.getZ());
        NpcProfile allyProfile = new NpcProfile(allyId, "PVP Ally", -1,
                base.getX() + 2, base.getY() + 1, base.getZ());
        NpcProfile enemyProfile = new NpcProfile(enemyId, "Hostile Clan NPC", -1,
                base.getX() + 5, base.getY() + 1, base.getZ());
        NpcProfile attackerProfile = new NpcProfile(neutralAttackerId, "Direct Attacker NPC", -1,
                base.getX() + 3, base.getY() + 1, base.getZ() + 4);
        for (NpcProfile profile : List.of(leaderProfile, allyProfile, enemyProfile, attackerProfile)) {
            profile.structureSites.put("gametest_fixture", "true");
            profile.dimensionId = level.dimension().identifier().toString();
            profile.homeDimensionId = level.dimension().identifier().toString();
            profile.health = 20;
            profile.hunger = 100;
            data.profiles.put(profile.uuid, profile);
        }

        var clanA = data.createNpcClan("PVP Test A", leaderId,
                base.getX(), base.getY(), base.getZ(), level.getGameTime());
        require(clanA != null, "could not create the first NPC clan");
        require(data.addNpcToClan(allyId, clanA.id), "could not add the ally to its clan");
        var clanB = data.createNpcClan("PVP Test B", enemyId,
                base.getX() + 5, base.getY(), base.getZ(), level.getGameTime());
        require(clanB != null, "could not create the hostile NPC clan");
        data.setClanRelation(clanA.id, clanB.id, -85);

        SmartPlayerEntity leader = spawnPvpTestNpc(level, base.offset(0, 1, 0), leaderId, "PVP Leader");
        SmartPlayerEntity ally = spawnPvpTestNpc(level, base.offset(2, 1, 0), allyId, "PVP Ally");
        SmartPlayerEntity enemy = spawnPvpTestNpc(level, base.offset(5, 1, 0), enemyId, "Hostile Clan NPC");
        SmartPlayerEntity directAttacker = null;

        try {
            // Keep the hostile faction outside the ally's scan for this first assertion;
            // otherwise the ally would correctly acquire that separate enemy.
            enemy.snapTo(base.getX() + 30.5D, base.getY() + 1, base.getZ() + 0.5D, 0.0F, 0.0F);
            // Same-clan NPCs are not automatic targets even when standing within reach.
            LiveNpcBrain.tick(ally);
            require(ally.getTarget() == null,
                    "an NPC selected its same-clan ally as a combat target");

            // A declared war between clans is sufficient for autonomous NPC-vs-NPC PvP.
            enemy.snapTo(base.getX() + 5.5D, base.getY() + 1, base.getZ() + 0.5D, 0.0F, 0.0F);
            LiveNpcBrain.tick(leader);
            require(leader.getTarget() == enemy,
                    "an NPC failed to acquire a nearby member of a hostile clan; target="
                            + leader.getTarget() + ", clanRelation="
                            + data.clanRelation(clanA.id, clanB.id)
                            + ", action=" + leaderProfile.lastAction);

            // Personal self-defence also overrides neutral diplomacy when another NPC
            // has explicitly begun targeting this individual.
            leader.setTarget(null);
            directAttacker = spawnPvpTestNpc(level, base.offset(3, 1, 4),
                    neutralAttackerId, "Direct Attacker NPC");
            directAttacker.setTarget(leader);
            LiveNpcBrain.tick(leader);
            require(leader.getTarget() == directAttacker,
                    "an NPC did not retaliate against a neutral NPC that directly targeted it; target="
                            + leader.getTarget() + ", action=" + leaderProfile.lastAction);

            helper.succeed();
        } finally {
            leader.discard();
            ally.discard();
            enemy.discard();
            if (directAttacker != null) directAttacker.discard();
            for (String id : List.of(leaderId, allyId, enemyId, neutralAttackerId)) {
                data.profiles.remove(id);
            }
            if (clanA != null) data.clans.remove(clanA.id);
            if (clanB != null) data.clans.remove(clanB.id);
            if (clanA != null && clanB != null) {
                data.setClanRelation(clanA.id, clanB.id, 0);
            }
            data.changed();
        }
    }

    private static SmartPlayerEntity spawnPvpTestNpc(ServerLevel level, BlockPos position,
                                                       String id, String name) {
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create PVP test entity " + name);
        npc.setUUID(UUID.fromString(id));
        npc.initializeProfile(name, -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.setNoAi(true);
        npc.snapTo(position.getX() + 0.5D, position.getY(), position.getZ() + 0.5D, 0.0F, 0.0F);
        require(level.addFreshEntity(npc), "server rejected PVP test entity " + name);
        return npc;
    }

    /**
     * A gather task with no resource in its local search area must fail quickly and
     * allow exploration to take over, rather than wandering indefinitely as "gather".
     */
    private static void verifyEmptyResourceTaskRelease(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = helper.absolutePos(BlockPos.ZERO).offset(8, 0, 8);
        for (int dx = -12; dx <= 12; dx++) {
            for (int dz = -12; dz <= 12; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.BEDROCK.defaultBlockState(), 3);
            }
        }

        String id = "00000000-0000-0000-0000-000000000865";
        NpcProfile profile = new NpcProfile(id, "Empty Resource Test", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.profession = "wanderer";
        profile.health = 20;
        profile.hunger = 100;
        profile.activeTask = "resource_gather";
        profile.activeTaskSince = level.getGameTime();
        profile.activeTaskDeadline = level.getGameTime() + 1_200L;
        data.profiles.put(id, profile);

        SmartPlayerEntity npc = spawnPvpTestNpc(level, base.above(), id, "Empty Resource Test");
        try {
            LiveNpcBrain.tick(npc);
            require("idle".equals(profile.activeTask),
                    "resource-gather task stayed active despite finding no resource; task="
                            + profile.activeTask + ", action=" + profile.lastAction
                            + ", deadline=" + profile.activeTaskDeadline);
            require(profile.taskCooldowns.getOrDefault("resource_gather", 0L) > level.getGameTime(),
                    "empty resource task did not receive a retry cooldown");

            LiveNpcBrain.tick(npc);
            require(!"resource_gather".equals(profile.activeTask),
                    "NPC immediately reselected an empty gather task instead of trying another goal");
            helper.succeed();
        } finally {
            npc.discard();
            data.profiles.remove(id);
            data.changed();
        }
    }

    private static void verifyShieldCounterWindows(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = new BlockPos(-850, 65, -850);
        int[] forcedChunks = forceGameTestArea(level, base);

        String npcId = UUID.randomUUID().toString();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) {
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("NPC could not be created for shield counter-window test");
        }
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("ShieldCounterTest", -1);
        npc.setNoAi(true);
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        npc.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 0.5D, -90.0F, 0.0F);

        net.minecraft.world.entity.monster.Monster zombie =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        if (zombie == null) {
            npc.discard();
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("zombie could not be created for shield counter-window test");
        }
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        zombie.snapTo(base.getX() + 2.5D, base.getY() + 1, base.getZ() + 0.5D, 180.0F, 0.0F);

        NpcProfile profile = new NpcProfile(npcId, "ShieldCounterTest", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.health = 20;
        profile.hunger = 100;
        data.profiles.put(npcId, profile);
        data.changed();

        boolean[] delayedCheckScheduled = {false};
        try {
            require(level.addFreshEntity(npc), "server rejected shield counter-window NPC");
            require(level.addFreshEntity(zombie), "server rejected shield counter-window zombie");
            zombie.setTarget(npc);
            npc.setTarget(zombie);

            long now = level.getGameTime();
            require(NpcCombatShield.maintain(npc, profile, zombie, now),
                    "NPC did not equip or activate its real off-hand shield");
            require(npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD),
                    "NPC did not begin a real vanilla shield block");
            long blockUntil = profile.taskCooldowns.getOrDefault("combat_shield_block_until", 0L);
            require(blockUntil > now, "shield block window was not scheduled");

            NpcCombatShield.maintain(npc, profile, zombie, blockUntil + 1L);
            require(!npc.isUsingItem() || !npc.getUseItem().is(Items.SHIELD),
                    "shield never lowered for a counterattack window");
            long counterUntil = profile.taskCooldowns.getOrDefault("combat_shield_counter_until", 0L);
            require(counterUntil > blockUntil,
                    "shield counterattack window was not scheduled after blocking");

            NpcCombatShield.maintain(npc, profile, zombie, counterUntil - 1L);
            require(!npc.isUsingItem() || !npc.getUseItem().is(Items.SHIELD),
                    "NPC raised its shield before the counterattack window ended");
            NpcCombatShield.maintain(npc, profile, zombie, counterUntil + 1L);
            require(npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD),
                    "NPC did not resume defensive blocking after the counterattack window");

            // Keep the defensive window returned by the real shield controller active.
            // Six real server ticks allow the item-use state to become authoritative.
            npc.setYRot(-90.0F);
            npc.setYHeadRot(-90.0F);
            require(npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD),
                    "NPC could not keep its vanilla shield raised for the hit test");

            helper.runAfterDelay(6, () -> {
                try {
                    // Reassert the facing at the moment of impact: the attacker is directly
                    // in front (+X, yaw -90) and the NPC has now held the shield long enough.
                    npc.setYRot(-90.0F);
                    npc.setYHeadRot(-90.0F);
                    float healthBeforeBlock = npc.getHealth();
                    npc.hurtServer(level, level.damageSources().mobAttack(zombie), 4.0F);
                    require(Math.abs(npc.getHealth() - healthBeforeBlock) < 0.001F,
                            "front-facing vanilla shield did not block the zombie's melee damage; "
                                    + "using=" + npc.isUsingItem() + ", yaw=" + npc.getYRot()
                                    + ", offhand=" + npc.getOffhandItem());
                    // The LivingShieldBlockEvent handler must apply the durability cost
                    // to the actual held stack. Sync that event-produced wear into storage.
                    require(profile.structureSites.containsKey("combat_shield_last_block"),
                            "no successful vanilla shield-block event reached SmartPlayer");
                    int heldShieldDamage = npc.getOffhandItem().getDamageValue();
                    require(heldShieldDamage > 0,
                            "successful shield block did not wear the NPC's off-hand shield");
                    NpcCombatShield.syncEquipment(npc, profile);
                    net.minecraft.world.item.ItemStack savedShield = profile.richInventory.stream()
                            .filter(stack -> stack != null && "minecraft:shield".equals(stack.itemId))
                            .map(stack -> stack.toItemStack(level.registryAccess()))
                            .filter(stack -> !stack.isEmpty() && stack.is(Items.SHIELD))
                            .findFirst().orElse(ItemStack.EMPTY);
                    require(!savedShield.isEmpty() && savedShield.getDamageValue() == heldShieldDamage,
                            "saved shield snapshot lost or changed the vanilla durability wear");
                    helper.succeed();
                } finally {
                    npc.discard();
                    zombie.discard();
                    data.profiles.remove(npcId);
                    data.changed();
                    releaseGameTestArea(level, forcedChunks);
                }
            });
            delayedCheckScheduled[0] = true;
        } finally {
            if (!delayedCheckScheduled[0]) {
                npc.discard();
                zombie.discard();
                data.profiles.remove(npcId);
                data.changed();
                releaseGameTestArea(level, forcedChunks);
            }
        }
    }

    private static void verifyCombatEnvironmentFlank(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = new BlockPos(-700, 65, 700);
        int[] forcedChunks = forceGameTestArea(level, base);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -4; dz <= 10; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 2, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        String npcId = UUID.randomUUID().toString();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) {
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("NPC could not be created for environmental flank test");
        }
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("ShieldFlankerTest", -1);
        npc.setNoAi(true);
        npc.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        net.minecraft.world.entity.monster.Monster target =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        if (target == null) {
            npc.discard();
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("zombie could not be created for environmental flank test");
        }
        target.setNoAi(true);
        target.setPersistenceRequired();
        target.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        target.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 6.5D, 180.0F, 0.0F);

        NpcProfile profile = new NpcProfile(npcId, "ShieldFlankerTest", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.health = 20;
        profile.hunger = 100;
        data.profiles.put(npcId, profile);
        data.changed();

        try {
            require(level.addFreshEntity(npc), "server rejected environmental flank NPC");
            require(level.addFreshEntity(target), "server rejected shielded flank opponent");
            target.startUsingItem(net.minecraft.world.InteractionHand.OFF_HAND);
            target.setTarget(npc);
            npc.setTarget(target);
            require(target.isUsingItem() && target.getUseItem().is(Items.SHIELD),
                    "flank opponent did not establish a real shield-blocking state");

            NpcCombatEnvironmentTactics.CombatPosition choice =
                    NpcCombatEnvironmentTactics.previewCombatPosition(level, npc, profile, target);
            require(choice != null && choice.maneuver() == NpcCombatEnvironmentTactics.Maneuver.FLANK,
                    "live world selector did not choose a flank against an actively blocking opponent: " + choice);
            require(NpcCombatEnvironmentTactics.maintainPosition(level, npc, profile, target, 200L),
                    "NPC did not start its reachable environmental flank route");
            BlockPos flank = npc.getPathfindingGoal();
            require(flank != null && !flank.equals(npc.blockPosition()),
                    "NPC did not receive a distinct flank destination");
            require(profile.lastAction.contains("flanking"),
                    "NPC failed to record its chosen environmental flank: " + profile.lastAction);

            npc.snapTo(flank.getX() + 0.5D, flank.getY(), flank.getZ() + 0.5D,
                    npc.getYRot(), npc.getXRot());
            npc.setOnGround(true);
            require(NpcCombatEnvironmentTactics.maintainPosition(level, npc, profile, target, 201L),
                    "NPC abandoned its flank after reaching the chosen angle");
            require(flank.equals(npc.getPathfindingGoal()),
                    "NPC oscillated away from its selected flank during its tactical cooldown");
            helper.succeed();
        } finally {
            npc.discard();
            target.discard();
            data.profiles.remove(npcId);
            data.changed();
            releaseGameTestArea(level, forcedChunks);
        }
    }

    private static void verifyCombatCoverPeek(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = new BlockPos(850, 65, -700);
        int[] forcedChunks = forceGameTestArea(level, base);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -2; dz <= 10; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 2, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        // A two-block pillar blocks the first firing line while a one-block side step
        // exposes a reachable lane. The fixture stays inside the actual travel boundary.
        level.setBlock(base.offset(0, 1, 4), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(base.offset(0, 2, 4), Blocks.STONE.defaultBlockState(), 3);

        String npcId = UUID.randomUUID().toString();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) {
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("NPC could not be created for cover/peek test");
        }
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("CoverPeekArcherTest", -1);
        npc.setNoAi(true);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        net.minecraft.world.entity.monster.Monster target =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:skeleton"))
                        .create(level, EntitySpawnReason.EVENT);
        if (target == null) {
            npc.discard();
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("skeleton could not be created for cover/peek test");
        }
        target.setNoAi(true);
        target.setPersistenceRequired();
        target.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.BOW));
        target.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 8.5D, 180.0F, 0.0F);

        NpcProfile profile = new NpcProfile(npcId, "CoverPeekArcherTest", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.health = 20;
        profile.hunger = 100;
        profile.addItem("minecraft:arrow", 12);
        require(profile.addStack(new ItemStack(Items.BOW), level.registryAccess()) == 1,
                "cover/peek NPC could not store its bow");
        data.profiles.put(npcId, profile);
        data.changed();

        try {
            require(level.addFreshEntity(npc), "server rejected cover/peek NPC");
            require(level.addFreshEntity(target), "server rejected ranged cover/peek opponent");
            npc.setTarget(target);
            require(!npc.hasLineOfSight(target),
                    "cover/peek fixture did not actually block the initial line of sight");

            NpcCombatEnvironmentTactics.CombatPosition preview =
                    NpcCombatEnvironmentTactics.previewCombatPosition(level, npc, profile, target);
            require(preview != null && preview.maneuver() == NpcCombatEnvironmentTactics.Maneuver.PEEK,
                    "world geometry did not produce a reachable cover/peek pair: " + preview);
            require(NpcCombatEnvironmentTactics.maintainPosition(level, npc, profile, target, 100L),
                    "NPC did not begin its cover approach");
            BlockPos cover = npc.getPathfindingGoal();
            require(cover != null && level.getBlockState(cover).isAir()
                            && !npc.hasLineOfSight(target),
                    "NPC's first tactical route did not end at a hidden cover position: " + cover);

            npc.snapTo(cover.getX() + 0.5D, cover.getY(), cover.getZ() + 0.5D, 0.0F, 0.0F);
            npc.setOnGround(true);
            require(NpcCombatEnvironmentTactics.maintainPosition(level, npc, profile, target, 101L),
                    "NPC did not transition from cover into its peek route");
            BlockPos peek = npc.getPathfindingGoal();
            require(peek != null && !peek.equals(cover),
                    "NPC did not select a distinct exposed peek position");
            npc.snapTo(peek.getX() + 0.5D, peek.getY(), peek.getZ() + 0.5D, 0.0F, 0.0F);
            npc.setOnGround(true);
            require(npc.hasLineOfSight(target),
                    "NPC's peek position did not expose a real line of sight to the ranged opponent");
            require(NpcCombatEnvironmentTactics.maintainPosition(level, npc, profile, target, 102L),
                    "NPC did not hold the brief exposed peek phase");
            require(profile.lastAction.contains("peek"),
                    "NPC did not record its actual cover-peek state: " + profile.lastAction);
            require(NpcRangedCombat.tryFire(level, npc, profile, target, 103L),
                    "NPC could see the target from its peek position but did not launch a real arrow");

            long exposedUntil = profile.taskCooldowns.getOrDefault(
                    "combat_environment_peek_until", 0L);
            require(exposedUntil > 102L, "peek did not schedule its brief exposure window");
            require(NpcCombatEnvironmentTactics.maintainPosition(
                            level, npc, profile, target, exposedUntil + 1L),
                    "NPC did not retreat after the peek exposure window expired");
            require(cover.equals(npc.getPathfindingGoal()),
                    "NPC's post-peek route did not return behind cover");

            npc.snapTo(cover.getX() + 0.5D, cover.getY(), cover.getZ() + 0.5D, 0.0F, 0.0F);
            npc.setOnGround(true);
            require(NpcCombatEnvironmentTactics.maintainPosition(
                            level, npc, profile, target, exposedUntil + 2L),
                    "NPC did not complete its retreat into cover");
            require("cooldown".equals(profile.structureSites.get("combat_environment_peek_phase")),
                    "NPC did not hold the protected cooldown phase before peeking again");
            helper.succeed();
        } finally {
            npc.discard();
            target.discard();
            data.profiles.remove(npcId);
            data.changed();
            releaseGameTestArea(level, forcedChunks);
        }
    }

    private static void verifySettlementStoragePlanner(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = new BlockPos(850, 65, -850);
        int[] forcedChunks = forceGameTestArea(level, base);
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 1, dz), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(base.offset(dx, 2, dz), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        BlockPos chestPos = base.offset(1, 1, -1);
        level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);

        String npcId = UUID.randomUUID().toString();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) {
            releaseGameTestArea(level, forcedChunks);
            throw new IllegalStateException("NPC could not be created for live storage-planner test");
        }
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("StoragePlannerTest", -1);
        npc.setNoAi(true);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        NpcProfile profile = new NpcProfile(npcId, "StoragePlannerTest", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.alive = true;
        profile.profession = "wanderer";
        profile.health = 20;
        profile.hunger = 100;
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeTier = NpcHouseBuilder.MAX_TIER;
        profile.homeX = base.getX();
        profile.homeY = base.getY();
        profile.homeZ = base.getZ();
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.dimensionId = profile.homeDimensionId;
        profile.homeStyle = "oak";
        profile.equippedTool = "minecraft:netherite_pickaxe";
        profile.structureSites.put("home_chest", "built|"
                + chestPos.getX() + "|" + chestPos.getY() + "|" + chestPos.getZ());
        profile.addItem("minecraft:stick", 64);
        data.profiles.put(npcId, profile);
        data.changed();

        try {
            for (net.minecraft.world.entity.Mob ambient :
                    level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                            npc.getBoundingBox().inflate(48.0D),
                            candidate -> candidate instanceof net.minecraft.world.entity.monster.Enemy)) {
                ambient.discard();
            }
            require(level.addFreshEntity(npc), "server rejected storage-planner NPC");
            require(NpcSettlementStorage.hasWork(level, data, profile),
                    "live planner did not detect safe surplus with a loaded home chest");
            LiveNpcBrain.tick(npc);
            // The individual equipment goal can outrank background stock work while
            // it still has a reachable mining target. This isolated fixture has none,
            // so the task planner must back it off and resume the available warehouse
            // operation on its next decision rather than remaining stuck on mining.
            if (profile.countItem("minecraft:stick") == 64) {
                require(profile.taskCooldowns.getOrDefault("strategic_progression", 0L)
                                > level.getGameTime(),
                        "empty strategic project did not enter planner backoff");
                LiveNpcBrain.tick(npc);
            }
            require(profile.countItem("minecraft:stick") == 2,
                    "live task planner did not resume and deposit the reserved stick surplus"
                            + " (activeTask=" + profile.activeTask
                            + ", lastAction=" + profile.lastAction
                            + ", sticks=" + profile.countItem("minecraft:stick")
                            + ", taskFailures=" + profile.taskFailures
                            + ", strategicGoal=" + profile.strategicGoal + ")");
            require(level.getBlockEntity(chestPos) instanceof net.minecraft.world.Container,
                    "home storage block was not a real vanilla container");
            net.minecraft.world.Container chest =
                    (net.minecraft.world.Container) level.getBlockEntity(chestPos);
            require(countContainerItem(chest, Items.STICK) == 62,
                    "live planner did not place the surplus into the real home chest");
            require(profile.lastAction.contains("stored"),
                    "live planner did not report the warehouse transfer: " + profile.lastAction);

            // With the home container absent, iron ingots go to the offline ledger using
            // their fixed eight-item profession/build reserve; a loaded chest later restores them.
            level.setBlock(chestPos, Blocks.AIR.defaultBlockState(), 3);
            profile.addItem("minecraft:iron_ingot", 64);
            int virtualDeposited = NpcSettlementStorage.depositSurplus(level, data, profile);
            require(virtualDeposited == 56,
                    "unloaded-home storage did not accept the bounded virtual surplus: moved="
                            + virtualDeposited + ", ironInInventory="
                            + profile.countItem("minecraft:iron_ingot") + ", ledger="
                            + profile.storageInventory.getOrDefault("minecraft:iron_ingot", 0));
            require(profile.storageInventory.getOrDefault("minecraft:iron_ingot", 0) == 56,
                    "virtual warehouse ledger did not retain the deposited iron ingots");
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            require(NpcSettlementStorage.materializeVirtualStock(level, data, profile) == 56,
                    "virtual warehouse stock did not materialize into the loaded chest");
            chest = (net.minecraft.world.Container) level.getBlockEntity(chestPos);
            require(countContainerItem(chest, Items.IRON_INGOT) == 56
                            && profile.storageInventory.getOrDefault("minecraft:iron_ingot", 0) == 0,
                    "warehouse materialization duplicated or lost the iron ingot stock");

            // One real bread plus five offline bread must satisfy the hunter's six-item reserve.
            chest.setItem(1, new ItemStack(Items.BREAD, 1));
            profile.storageInventory.put("minecraft:bread", 5);
            profile.profession = "hunter";
            profile.hunger = 35;
            require(NpcSettlementStorage.hasFoodAvailable(level, data, profile),
                    "hunter did not see food in its loaded/virtual shared stock");
            require(NpcSettlementStorage.withdrawNeeded(level, data, profile) == 6,
                    "warehouse did not combine physical and virtual bread to satisfy the hunter's reserve");
            require(profile.countItem("minecraft:bread") == 6
                            && profile.storageInventory.getOrDefault("minecraft:bread", 0) == 0
                            && chest.getItem(1).isEmpty(),
                    "warehouse withdrawal left an inconsistent physical/virtual bread balance");

            // A later unload/reload cycle can materialize additional stock without losing it.
            profile.storageInventory.put("minecraft:bread", 3);
            require(NpcSettlementStorage.materializeVirtualStock(level, data, profile) == 3,
                    "later virtual stock did not materialize after the first withdrawal");
            require(countContainerItem(chest, Items.BREAD) == 3
                            && profile.storageInventory.getOrDefault("minecraft:bread", 0) == 0,
                    "later warehouse materialization duplicated or lost food");
            helper.succeed();
        } finally {
            npc.discard();
            data.profiles.remove(npcId);
            data.changed();
            releaseGameTestArea(level, forcedChunks);
        }
    }

    private static void verifyCombatExcludesBackgroundJobs(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos base = helper.absolutePos(BlockPos.ZERO).offset(8, 0, 8);
        require(level.hasChunkAt(base), "combat/farm test area is not loaded");

        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                level.setBlock(base.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), 3);
            }
        }
        BlockPos soil = base.offset(2, 0, 0);
        BlockPos crop = soil.above();
        level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 3);
        level.setBlock(crop, Blocks.WHEAT.defaultBlockState()
                .setValue(CropBlock.AGE, 7), 3);

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "farmer NPC could not be created for combat exclusivity test");
        String npcId = "00000000-0000-0000-0000-000000000851";
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("CombatFarmTest", -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.setNoAi(true);
        // The NPC starts at the real farm work point outside the farmstead entrance.
        npc.snapTo(base.getX() + 0.5D, base.getY() + 1, base.getZ() + 5.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        NpcProfile profile = new NpcProfile(npcId, "CombatFarmTest", -1,
                base.getX(), base.getY() + 1, base.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "farmer";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeTier = 1;
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeX = base.getX();
        profile.homeY = base.getY();
        profile.homeZ = base.getZ();
        profile.structureSites.put("farmstead",
                "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
        profile.equippedTool = "minecraft:iron_sword";
        profile.health = 20;
        profile.hunger = 100;
        profile.lastFarmWorkTick = level.getGameTime() - 100L;
        profile.addItem("minecraft:wheat_seeds", 8);
        data.profiles.put(profile.uuid, profile);
        data.changed();
        require(level.addFreshEntity(npc), "server rejected combat/farm test NPC");

        // Explicit stay is stronger than routine farm work and cancels any abandoned
        // tree-harvest queue instead of allowing a background job to keep running.
        profile.commandMode = "stay";
        profile.treeHarvestActive = true;
        profile.treeHarvestDimensionId = level.dimension().identifier().toString();
        profile.treeHarvestQueue.add(base.offset(3, 1, 0).asLong());
        LiveNpcBrain.tick(npc);
        require(level.getBlockState(crop).getValue(CropBlock.AGE) == CropBlock.MAX_AGE
                        && profile.countItem("minecraft:wheat") == 0,
                "explicit stay command did not pre-empt background farm work");
        require(!profile.treeHarvestActive && profile.treeHarvestQueue.isEmpty(),
                "explicit stay command did not cancel the old tree-harvest work order");
        profile.commandMode = "autonomous";

        net.minecraft.world.entity.monster.Monster zombie =
                (net.minecraft.world.entity.monster.Monster) BuiltInRegistries.ENTITY_TYPE
                        .getValue(Identifier.parse("minecraft:zombie"))
                        .create(level, EntitySpawnReason.EVENT);
        require(zombie != null, "combat/farm test zombie could not be created");
        zombie.setNoAi(true);
        zombie.setPersistenceRequired();
        zombie.snapTo(base.getX() + 4.5D, base.getY() + 1, base.getZ() + 0.5D, 180.0F, 0.0F);
        require(level.addFreshEntity(zombie), "server rejected combat/farm test zombie");
        require(NpcCombatEngagement.engageUnclaimedEnemy(npc, zombie),
                "NPC could not establish the combat target for background exclusion");
        npc.setTarget(zombie);

        LiveNpcBrain.tick(npc);
        require(npc.getTarget() == zombie,
                "NPC lost the live hostile target during its combat maintenance cycle");
        require(level.getBlockState(crop).is(Blocks.WHEAT)
                        && level.getBlockState(crop).getValue(CropBlock.AGE) == CropBlock.MAX_AGE,
                "farmer harvested its crop while an enemy target owned the brain");
        require(profile.countItem("minecraft:wheat") == 0,
                "background farm job changed the inventory during combat");

        zombie.discard();
        npc.setTarget(null);
        long resumeTick = level.getGameTime();
        profile.lastFarmWorkTick = resumeTick - 100L;
        require(NpcFarming.workDue(level, profile),
                "farm work was not due immediately after combat ended; lastFarmWorkTick="
                        + profile.lastFarmWorkTick + ", now=" + resumeTick
                        + ", farmstead=" + profile.structureSites.get("farmstead"));
        LiveNpcBrain.tick(npc);
        BlockPos expectedFarmWork = NpcFarming.workPosition(profile);
        require(profile.lastFarmWorkTick >= resumeTick,
                "live brain did not execute due farm work after the target was released");
        require(profile.countItem("minecraft:wheat") > 0,
                "farm work did not resume after combat ended; activeTask=" + profile.activeTask
                        + ", lastAction=" + profile.lastAction
                        + ", farmWork=" + expectedFarmWork
                        + ", distanceSquared=" + npc.distanceToSqr(
                                expectedFarmWork.getX() + 0.5D, expectedFarmWork.getY(),
                                expectedFarmWork.getZ() + 0.5D)
                        + ", farmScore=" + NpcGoalScorer.score(profile, "farm_work", 68)
                        + ", strategicScore=" + NpcGoalScorer.score(
                                profile, "strategic_progression", 78));
        require(level.getBlockState(crop).is(Blocks.WHEAT)
                        && level.getBlockState(crop).getValue(CropBlock.AGE) == 0,
                "farm did not replant after combat ended");

        npc.discard();
        data.profiles.remove(profile.uuid);
        data.changed();
        helper.succeed();
    }

    private static void verifyLiveDeathPreservesEquipmentComponents(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        // Keep this death/drop arena away from the ranged-combat fixture at (700,700).
        BlockPos origin = new BlockPos(960, 64, 960);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        for (int x = origin.getX(); x <= origin.getX() + 4; x++) {
            for (int z = origin.getZ(); z <= origin.getZ() + 4; z++) {
                level.setBlock(new BlockPos(x, 64, z), Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, 65, z), Blocks.AIR.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x, 66, z), Blocks.AIR.defaultBlockState(), 3);
            }
        }

        BlockPos feet = origin.offset(2, 1, 2);
        SmartPlayerEntity npc = createSurvivalTestNpc(
                level, data, feet, "Death Component Test NPC");
        require(npc != null, "could not create live death-component NPC");
        NpcProfile profile = data.profile(npc.getUUID().toString());
        require(profile != null, "live death-component NPC profile was not registered");

        ItemStack blade = new ItemStack(Items.DIAMOND_SWORD);
        blade.set(DataComponents.CUSTOM_NAME, Component.literal("Death Test Blade"));
        blade.setDamageValue(17);
        profile.equippedTool = "minecraft:diamond_sword";
        profile.equippedToolDamage = 17;
        profile.equippedToolData = dev.shuterok.smartplayers.data.NpcStoredStack
                .encodeSingle(blade, level.registryAccess());
        require(!profile.equippedToolData.isBlank(), "could not encode named, damaged death-test blade");
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, blade.copy());

        ItemStack helmet = new ItemStack(Items.DIAMOND_HELMET);
        helmet.set(DataComponents.CUSTOM_NAME, Component.literal("Death Test Helmet"));
        helmet.setDamageValue(11);
        profile.helmet = "minecraft:diamond_helmet";
        profile.helmetDamage = 11;
        profile.helmetData = dev.shuterok.smartplayers.data.NpcStoredStack
                .encodeSingle(helmet, level.registryAccess());
        require(!profile.helmetData.isBlank(), "could not encode named, damaged death-test helmet");
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, helmet.copy());
        profile.addItem("minecraft:diamond", 2);
        profile.health = 1;
        npc.setHealth(1.0F);

        require(npc.hurtServer(level, level.damageSources().generic(), 5.0F),
                "lethal live damage was rejected by the NPC entity");
        require(!profile.alive && profile.deaths == 1,
                "real LivingDeathEvent did not transition the live NPC profile to dead: health="
                        + npc.getHealth() + ", alive=" + profile.alive
                        + ", deaths=" + profile.deaths + ", cause=" + profile.deathCause);

        boolean needsDeferredMaterialization = profile.pendingDeathDrops;
        if (needsDeferredMaterialization) {
            require(profile.pendingDeathTool.equals("minecraft:diamond_sword")
                            && !profile.pendingDeathToolData.isBlank()
                            && profile.pendingDeathHelmet.equals("minecraft:diamond_helmet")
                            && !profile.pendingDeathHelmetData.isBlank()
                            && profile.pendingDeathInventory.getOrDefault("minecraft:diamond", 0) == 2,
                    "rejected immediate death drops were not preserved in the old-life retry queue: "
                            + "pendingDrops=" + profile.pendingDeathDrops
                            + ", tool=" + profile.pendingDeathTool
                            + ", toolDataBlank=" + profile.pendingDeathToolData.isBlank()
                            + ", helmet=" + profile.pendingDeathHelmet
                            + ", helmetDataBlank=" + profile.pendingDeathHelmetData.isBlank()
                            + ", inventory=" + profile.pendingDeathInventory);
        } else {
            require(profile.pendingDeathTool.isBlank() && profile.pendingDeathHelmet.isBlank()
                            && profile.pendingDeathInventory.isEmpty(),
                    "immediate world drops succeeded but the dead profile retained a second copy");
        }

        // Depending on server lifecycle timing, the death callback can either insert
        // ItemEntities immediately or preserve the drops for the standard next-tick retry.
        // Both paths must produce the same exact world loot with no duplicates.
        helper.runAfterDelay(1, () -> {
            if (profile.pendingDeathDrops) {
                NpcSimulation.materializePendingDeathLoot(level, data, profile);
            }
            require(!profile.pendingDeathDrops
                            && profile.pendingDeathInventory.isEmpty()
                            && profile.pendingDeathTool.isBlank()
                            && profile.pendingDeathHelmet.isBlank(),
                    "old-life death drop queue did not drain after entity removal: "
                            + "inventory=" + profile.pendingDeathInventory
                            + ", tool=" + profile.pendingDeathTool
                            + ", helmet=" + profile.pendingDeathHelmet
                            + ", pending=" + profile.pendingDeathDrops);

            BlockPos deathPosition = new BlockPos(profile.deathX, profile.deathY, profile.deathZ);
            net.minecraft.world.phys.AABB dropArea = new net.minecraft.world.phys.AABB(
                    deathPosition.getX() - 2, level.getMinY(), deathPosition.getZ() - 2,
                    deathPosition.getX() + 3, level.getMaxY(), deathPosition.getZ() + 3);
            List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, dropArea,
                    item -> item.isAlive() && !item.getItem().isEmpty());
            ItemStack bladeDrop = drops.stream().map(ItemEntity::getItem)
                    .filter(stack -> stack.is(Items.DIAMOND_SWORD)).findFirst().orElse(ItemStack.EMPTY);
            ItemStack helmetDrop = drops.stream().map(ItemEntity::getItem)
                    .filter(stack -> stack.is(Items.DIAMOND_HELMET)).findFirst().orElse(ItemStack.EMPTY);
            int diamondCount = drops.stream().map(ItemEntity::getItem)
                    .filter(stack -> stack.is(Items.DIAMOND)).mapToInt(ItemStack::getCount).sum();

            require(!bladeDrop.isEmpty()
                            && bladeDrop.getDamageValue() == 17
                            && bladeDrop.has(DataComponents.CUSTOM_NAME)
                            && "Death Test Blade".equals(
                                    bladeDrop.get(DataComponents.CUSTOM_NAME).getString()),
                    "deferred live death lost the equipped blade's custom name or durability: "
                            + bladeDrop + ", allDrops=" + drops.stream().map(ItemEntity::getItem).toList());
            require(!helmetDrop.isEmpty()
                            && helmetDrop.getDamageValue() == 11
                            && helmetDrop.has(DataComponents.CUSTOM_NAME)
                            && "Death Test Helmet".equals(
                                    helmetDrop.get(DataComponents.CUSTOM_NAME).getString()),
                    "deferred live death lost the equipped helmet's custom name or durability: "
                            + helmetDrop + ", allDrops=" + drops.stream().map(ItemEntity::getItem).toList());
            require(diamondCount == 2,
                    "live death inventory was lost or duplicated: diamonds=" + diamondCount
                            + ", deferred=" + needsDeferredMaterialization
                            + ", allDrops=" + drops.stream().map(ItemEntity::getItem).toList());
            // A second pass must be a no-op, irrespective of whether the first pass
            // used immediate drops or the persisted retry queue.
            NpcSimulation.materializePendingDeathLoot(level, data, profile);
            int diamondsAfterRetry = level.getEntitiesOfClass(ItemEntity.class, dropArea).stream()
                    .filter(item -> item.getItem().is(Items.DIAMOND))
                    .mapToInt(item -> item.getItem().getCount()).sum();
            require(diamondsAfterRetry == 2,
                    "retrying live death materialization duplicated or lost inventory: "
                            + diamondsAfterRetry);
            require(profile.equippedTool.isBlank() && profile.equippedToolData.isBlank()
                            && profile.helmet.isBlank() && profile.helmetData.isBlank(),
                    "old-life equipped components leaked into the new life");
            require(!profile.pendingDeathDrops,
                    "death loot queue remained pending after successful world materialization");

            npc.discard();
            data.profiles.remove(profile.uuid);
            data.changed();
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    level.setChunkForced(cx, cz, false);
                }
            }
            helper.succeed();
        });
    }

    private static SmartPlayerEntity createSurvivalTestNpc(ServerLevel level,
                                                            SmartPlayersSavedData data,
                                                            BlockPos feet, String name) {
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (npc == null) return null;
        String id = UUID.randomUUID().toString();
        npc.setUUID(UUID.fromString(id));
        npc.initializeProfile(name, -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.setNoAi(true);
        npc.snapTo(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        NpcProfile profile = new NpcProfile(id, name, -1, feet.getX(), feet.getY(), feet.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "lumberjack";
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeDimensionId = profile.dimensionId;
        profile.homeX = feet.getX();
        profile.homeY = feet.getY() - 1;
        profile.homeZ = feet.getZ();
        data.profiles.put(profile.uuid, profile);
        require(level.addFreshEntity(npc), "server rejected live survival-test NPC " + name);
        return npc;
    }

    /**
     * Full world-backed death recovery: death snapshot -> NBT save/load -> timed respawn ->
     * old-life drops materialized exactly once -> same UUID materialized with new-life equipment.
     */
    private static void verifyDeathRespawnRecovery(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // Keep this scenario isolated from the server's live 100-NPC population: the
        // normal tick loop must not independently flush the same death queue while the
        // test is simulating a save/restore boundary.
        SmartPlayersSavedData liveData = new SmartPlayersSavedData();
        BlockPos floor = helper.absolutePos(BlockPos.ZERO);
        // Give the real spawn-position resolver a broad, unobstructed platform. The loot
        // entities are deliberately left on the same platform to exercise drop/respawn overlap.
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos pad = floor.offset(dx, 0, dz);
                level.setBlock(pad, Blocks.STONE.defaultBlockState(), 3);
                for (int dy = 1; dy <= 3; dy++) {
                    level.setBlock(pad.above(dy), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }

        String npcId = UUID.randomUUID().toString();
        NpcProfile profile = new NpcProfile(npcId, "Recovery Test NPC", -1,
                floor.getX(), floor.getY() + 1, floor.getZ());
        profile.addItem("minecraft:diamond", 5);

        ItemStack oldBow = new ItemStack(Items.BOW);
        oldBow.setDamageValue(23);
        require(profile.addStack(oldBow) == 1, "old-life bow was not accepted into NPC inventory");

        ItemStack oldPickaxe = new ItemStack(Items.IRON_PICKAXE);
        oldPickaxe.setDamageValue(37);
        profile.equippedTool = "minecraft:iron_pickaxe";
        profile.equippedToolDamage = 37;
        profile.equippedToolData = dev.shuterok.smartplayers.data.NpcStoredStack
                .encodeSingle(oldPickaxe, level.registryAccess());
        require(!profile.equippedToolData.isBlank(), "could not encode old-life equipped pickaxe");

        ItemStack oldHelmet = new ItemStack(Items.DIAMOND_HELMET);
        oldHelmet.setDamageValue(14);
        oldHelmet.set(DataComponents.CUSTOM_NAME, Component.literal("Old-life recovery helmet"));
        profile.helmet = "minecraft:diamond_helmet";
        profile.helmetDamage = 14;
        profile.helmetData = dev.shuterok.smartplayers.data.NpcStoredStack
                .encodeSingle(oldHelmet, level.registryAccess());
        require(!profile.helmetData.isBlank(), "could not encode old-life named helmet");

        profile.structureSites.put("gametest_fixture", "true");
        liveData.profiles.put(npcId, profile);
        long deathTick = level.getGameTime();
        liveData.markNpcDead(npcId, "gametest", deathTick);
        require(!profile.alive && profile.deaths == 1 && profile.pendingDeathDrops,
                "death did not transition the NPC into a queued old-life state");
        require(profile.inventory.isEmpty() && profile.richInventory.isEmpty(),
                "death did not detach the old-life inventory");

        var encoded = SmartPlayersSavedData.CODEC.encodeStart(NbtOps.INSTANCE, liveData).result()
                .orElseThrow(() -> new IllegalStateException("death recovery NBT encoding failed"));
        SmartPlayersSavedData restoredData = SmartPlayersSavedData.CODEC.parse(NbtOps.INSTANCE, encoded).result()
                .orElseThrow(() -> new IllegalStateException("death recovery NBT decoding failed"));
        NpcProfile restoredProfile = restoredData.profile(npcId);
        require(restoredProfile != null && !restoredProfile.alive
                        && restoredProfile.pendingDeathDrops
                        && restoredProfile.pendingDeathInventory.getOrDefault("minecraft:diamond", 0) == 5,
                "save/load lost the dead NPC identity or queued inventory");
        require(restoredProfile.pendingDeathInventoryStacks.size() == 1
                        && restoredProfile.pendingDeathInventoryStacks.getFirst().toItemStack().getDamageValue() == 23,
                "save/load lost the old-life bow durability");

        helper.runAfterDelay(1_200, () -> {
            NpcRespawnManager.tick(restoredData, level.getGameTime());
            require(restoredProfile.alive && restoredProfile.respawnCount == 1
                            && restoredProfile.deaths == 1,
                    "the same NPC identity did not respawn exactly once at its deadline");
            require(restoredProfile.health == 20 && restoredProfile.hunger == 100
                            && restoredProfile.pendingDeathDrops,
                    "respawn did not restore survival needs or retain old-life drops");

            // GameTest sites are allocated millions of blocks from spawn; temporarily place
            // this integration scenario inside the small survival border while testing real
            // ItemEntity insertion. The exact original border is restored in finally below.
            var worldBorder = level.getWorldBorder();
            double previousBorderX = worldBorder.getCenterX();
            double previousBorderZ = worldBorder.getCenterZ();
            double previousBorderSize = worldBorder.getSize();
            worldBorder.setCenter(floor.getX() + 0.5D, floor.getZ() + 0.5D);
            worldBorder.setSize(128.0D);
            try {
                // New-life possessions must never enter the pending old-life death-drop queue.
                restoredProfile.addItem("minecraft:emerald", 2);
                restoredProfile.equippedTool = "minecraft:stone_pickaxe";
                restoredProfile.equippedToolDamage = 3;
                restoredProfile.equippedToolData = "";

                BlockPos deathPosition = new BlockPos(restoredProfile.deathX,
                        restoredProfile.deathY, restoredProfile.deathZ);
                require(level.hasChunkAt(deathPosition) && worldBorder.isWithinBounds(deathPosition),
                        "death drop location is not loaded/in border: pos=" + deathPosition
                                + ", borderCenter=" + worldBorder.getCenterX() + "," + worldBorder.getCenterZ()
                                + ", borderSize=" + worldBorder.getSize());
                NpcSimulation.materializePendingDeathLoot(level, restoredData, restoredProfile);
            require(!restoredProfile.pendingDeathDrops
                            && restoredProfile.pendingDeathInventory.isEmpty()
                            && restoredProfile.pendingDeathInventoryStacks.isEmpty(),
                    "materialized death-drop queue was not cleared");
            require(restoredProfile.countItem("minecraft:emerald") == 2,
                    "old-life drop materialization altered the new-life inventory");

            net.minecraft.world.phys.AABB dropArea = new net.minecraft.world.phys.AABB(
                    floor.getX() - 2, level.getMinY(), floor.getZ() - 2,
                    floor.getX() + 3, level.getMaxY(), floor.getZ() + 3);
            java.util.List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, dropArea);
            int diamonds = drops.stream().filter(drop -> drop.getItem().is(Items.DIAMOND))
                    .mapToInt(drop -> drop.getItem().getCount()).sum();
            require(diamonds == 5, "old-life diamonds were lost or duplicated: " + diamonds
                    + ", death=" + deathPosition + ", dropY="
                    + level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                            restoredProfile.deathX, restoredProfile.deathZ)
                    + ", drops=" + level.getEntitiesOfClass(ItemEntity.class, dropArea).stream()
                            .map(drop -> drop.getItem() + "@" + drop.blockPosition()).toList()
                    + ", action=" + restoredProfile.lastAction);

            ItemStack droppedBow = drops.stream().map(ItemEntity::getItem)
                    .filter(stack -> stack.is(Items.BOW)).findFirst().orElse(ItemStack.EMPTY);
            require(!droppedBow.isEmpty() && droppedBow.getDamageValue() == 23,
                    "old-life bow was not dropped with its original durability");

            ItemStack droppedPickaxe = drops.stream().map(ItemEntity::getItem)
                    .filter(stack -> stack.is(Items.IRON_PICKAXE)).findFirst().orElse(ItemStack.EMPTY);
            require(!droppedPickaxe.isEmpty() && droppedPickaxe.getDamageValue() == 37,
                    "old-life equipped pickaxe was not dropped with its original durability");

            ItemStack droppedHelmet = drops.stream().map(ItemEntity::getItem)
                    .filter(stack -> stack.is(Items.DIAMOND_HELMET)).findFirst().orElse(ItemStack.EMPTY);
            require(!droppedHelmet.isEmpty() && droppedHelmet.getDamageValue() == 14
                            && droppedHelmet.has(DataComponents.CUSTOM_NAME)
                            && "Old-life recovery helmet".equals(
                                    droppedHelmet.get(DataComponents.CUSTOM_NAME).getString()),
                    "old-life armor lost its durability or custom name during drop materialization");

            // A second materialization attempt must be a no-op, not a second copy of the old loot.
            NpcSimulation.materializePendingDeathLoot(level, restoredData, restoredProfile);
            int diamondsAfterRetry = level.getEntitiesOfClass(ItemEntity.class, dropArea).stream()
                    .filter(drop -> drop.getItem().is(Items.DIAMOND))
                    .mapToInt(drop -> drop.getItem().getCount()).sum();
            require(diamondsAfterRetry == 5,
                    "retrying death-loot materialization duplicated the old-life diamonds");

            SmartPlayerEntity materialized = NpcSimulation.materializeNpcEntity(level, restoredProfile);
            if (materialized == null) {
                BlockPos probe = new BlockPos(restoredProfile.x, restoredProfile.y, restoredProfile.z);
                BlockPos feet = new BlockPos(restoredProfile.x,
                        level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                                restoredProfile.x, restoredProfile.z), restoredProfile.z);
                throw new IllegalStateException("respawned NPC was not materialized; alive="
                        + restoredProfile.alive + ", uuid=" + restoredProfile.uuid
                        + ", existing=" + level.getEntity(UUID.fromString(npcId))
                        + ", lastAction=" + restoredProfile.lastAction
                        + ", probeLoaded=" + level.hasChunkAt(probe)
                        + ", feet=" + feet + ", feetBlock=" + level.getBlockState(feet)
                        + ", headBlock=" + level.getBlockState(feet.above())
                        + ", floorBlock=" + level.getBlockState(feet.below()));
            }
            require(materialized.getUUID().toString().equals(npcId)
                            && level.getEntity(materialized.getUUID()) == materialized,
                    "respawned NPC was materialized with a different UUID or not indexed in the level");
            require(materialized.getHealth() == 20.0F
                            && materialized.getMainHandItem().is(Items.STONE_PICKAXE)
                            && materialized.getMainHandItem().getDamageValue() == 3,
                    "materialized NPC did not receive its new-life health and equipment");
            require(NpcSimulation.materializeNpcEntity(level, restoredProfile) == null,
                    "a second materialization created a duplicate NPC entity");
            materialized.discard();

                helper.succeed();
            } finally {
                worldBorder.setCenter(previousBorderX, previousBorderZ);
                worldBorder.setSize(previousBorderSize);
            }
        });
    }

    /**
     * Exercises ten in-game minutes of the real server tick hook, cycling the full
     * 100-NPC offline cursor repeatedly before checking survival and persistence invariants.
     */
    private static void verifySimulationSoak(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        java.util.Map<String, Integer> startingDecisions = new java.util.HashMap<>();
        data.profiles.forEach((id, profile) -> {
            if (!isGameTestFixtureProfile(profile)) startingDecisions.put(id, profile.decisions);
        });
        long startTick = level.getGameTime();

        helper.runAfterDelay(12_000, () -> {
            SmartPlayersSavedData current = SmartPlayersSavedData.get(level.getServer());
            long population = worldNpcProfileCount(current);
            require(population == NpcSimulation.NPC_COUNT,
                    "long-running simulation changed the 100-NPC population: world=" + population
                            + ", savedProfiles=" + current.profiles.size()
                            + ", temporaryGameTestFixtures=" + gameTestFixtureCount(current));

            int progressedProfiles = 0;
            for (NpcProfile profile : current.profiles.values()) {
                if (isGameTestFixtureProfile(profile)) continue;
                require(profile.hunger >= 0 && profile.hunger <= 100,
                        "long-running simulation produced invalid hunger for " + profile.name);
                require(profile.health >= 0 && profile.health <= 20,
                        "long-running simulation produced invalid health for " + profile.name);
                require(profile.usedInventorySlots() <= NpcProfile.INVENTORY_SLOTS,
                        "NPC inventory exceeded 36 slots: " + profile.name);
                require(profile.totalItems() <= NpcProfile.MAX_INVENTORY_ITEMS,
                        "NPC inventory exceeded the item capacity: " + profile.name);
                require(profile.activeTask != null && !profile.activeTask.isBlank(),
                        "NPC lost its active task state: " + profile.name);
                if (profile.decisions > startingDecisions.getOrDefault(profile.uuid, 0)
                        && profile.lastSimTick >= startTick) {
                    progressedProfiles++;
                }
                if (profile.richInventory != null) {
                    for (var stack : profile.richInventory) {
                        require(stack != null && stack.isValid(),
                                "long-running simulation retained an invalid rich stack: " + profile.name);
                    }
                }
            }
            require(progressedProfiles >= 95,
                    "fewer than 95 NPC profiles advanced during the 2,400-tick soak: "
                            + progressedProfiles);

            var encoded = SmartPlayersSavedData.CODEC.encodeStart(NbtOps.INSTANCE, current).result()
                    .orElseThrow(() -> new IllegalStateException("long-running NPC save encoding failed"));
            SmartPlayersSavedData restored = SmartPlayersSavedData.CODEC.parse(NbtOps.INSTANCE, encoded).result()
                    .orElseThrow(() -> new IllegalStateException("long-running NPC save decoding failed"));
            require(worldNpcProfileCount(restored) == NpcSimulation.NPC_COUNT,
                    "long-running save/load lost NPC profiles");
            for (NpcProfile profile : current.profiles.values()) {
                NpcProfile loaded = restored.profile(profile.uuid);
                require(loaded != null && loaded.totalItems() == profile.totalItems(),
                        "long-running save/load changed inventory totals for " + profile.name);
                require(loaded != null && loaded.usedInventorySlots() <= NpcProfile.INVENTORY_SLOTS,
                        "long-running save/load produced an invalid inventory for " + profile.name);
            }
            require(restored.resourcePools.size() == current.resourcePools.size(),
                    "long-running save/load lost regional resource pools");
            helper.succeed();
        });
    }


    /**
     * End-to-end live route regression. This deliberately runs real server ticks:
     * entity physics and PathfinderMob navigation advance between brain decisions.
     * The previous obstacle test only called the planner synchronously and teleported
     * the NPC, so it could not catch a mob that never physically follows its route.
     */
    /**
     * Regression coverage for resource discovery in all three dimensions and for
     * protecting NPC homes and untracked village houses from the lumber search.
     */
    private static void verifyVerticalResourceSearchAndTreeProtection(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos origin = new BlockPos(250, 96, 250);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunkAt(new ChunkPos(cx, cz).getWorldPosition());
            }
        }

        String npcId = UUID.randomUUID().toString();
        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create vertical-resource test NPC");
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("VerticalResourceTest", -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        NpcProfile profile = new NpcProfile(npcId, "VerticalResourceTest", -1,
                origin.getX(), origin.getY(), origin.getZ());
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "lumberjack";
        profile.homeBuilt = true;
        profile.homeTier = 1;
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.dimensionId = level.dimension().identifier().toString();
        profile.homeX = 245;
        profile.homeY = 64;
        profile.homeZ = 250;
        data.profiles.put(profile.uuid, profile);
        data.changed();

        // The NPC's own wooden house: its log pillars must never be treated as trees.
        BlockPos ownHomeLog = new BlockPos(245, 65, 250);
        level.setBlock(ownHomeLog.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        for (int dy = 0; dy < 5; dy++) {
            level.setBlock(ownHomeLog.above(dy), Blocks.OAK_LOG.defaultBlockState(), 3);
        }
        for (int dy = 0; dy < 3; dy++) {
            level.setBlock(ownHomeLog.offset(1, dy, 0), Blocks.OAK_PLANKS.defaultBlockState(), 3);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(ownHomeLog.offset(dx, 5, dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
            }
        }

        // A village-style home has no player/NPC ownership marker, so structure shape
        // (plank walls/floor near a log pillar) must also protect it.
        BlockPos villageLog = new BlockPos(254, 65, 250);
        level.setBlock(villageLog.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        for (int dy = 0; dy < 5; dy++) {
            level.setBlock(villageLog.above(dy), Blocks.OAK_LOG.defaultBlockState(), 3);
        }
        for (int dx = 1; dx <= 2; dx++) {
            for (int dy = 0; dy <= 3; dy++) {
                level.setBlock(villageLog.offset(dx, dy, 0), Blocks.OAK_PLANKS.defaultBlockState(), 3);
            }
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(villageLog.offset(dx, 5, dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
            }
        }

        // A genuine oak tree is lower than the NPC by over thirty blocks.
        BlockPos lowTree = new BlockPos(262, 65, 250);
        level.setBlock(lowTree.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        for (int dy = 0; dy < 10; dy++) {
            level.setBlock(lowTree.above(dy), Blocks.OAK_LOG.defaultBlockState(), 3);
        }
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (Math.abs(dx) + Math.abs(dz) <= 3) {
                    level.setBlock(lowTree.offset(dx, 10, dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
                    level.setBlock(lowTree.offset(dx, 11, dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
                }
            }
        }

        try {
            npc.snapTo(250.5D, 96.0D, 250.5D, 0.0F, 0.0F);
            BlockPos selectedLowTree = LiveNpcBrain.previewNearestLogForTesting(level, npc);
            require(lowTree.equals(selectedLowTree),
                    "lumber scan must ignore the NPC's own house and a nearby village house, "
                            + "then find the real tree below it; selected=" + selectedLowTree
                            + ", ownHomeLog=" + level.getBlockState(ownHomeLog)
                            + ", villageLog=" + level.getBlockState(villageLog));

            // Starting a session from a middle trunk log must normalize back to the
            // bottom and capture the entire vertical trunk, not just the upper half.
            BlockPos upperTrunkLog = lowTree.above(5);
            require(NpcTreeHarvestSession.begin(level, npc, profile, upperTrunkLog),
                    "tree session did not start from a valid middle-trunk target");
            require(profile.treeHarvestRootY == lowTree.getY()
                            && NpcTreeHarvestSession.remaining(profile) == 10,
                    "tree session failed to normalize to the trunk base and capture every log; rootY="
                            + profile.treeHarvestRootY
                            + ", queued=" + NpcTreeHarvestSession.remaining(profile));
            NpcTreeHarvestSession.clear(profile);

            // Removing the base log must not make the rest of the same tree invisible.
            level.setBlock(lowTree, Blocks.AIR.defaultBlockState(), 3);
            BlockPos nextLog = LiveNpcBrain.previewNearestLogForTesting(level, npc);
            require(lowTree.above().equals(nextLog),
                    "tree harvesting lost the remaining trunk after its first log was cut; next=" + nextLog);

            // Once the natural tree is gone, neither house may be selected as replacement wood.
            for (int dy = 1; dy < 10; dy++) {
                level.setBlock(lowTree.above(dy), Blocks.AIR.defaultBlockState(), 3);
            }
            require(LiveNpcBrain.previewNearestLogForTesting(level, npc) == null,
                    "lumber scan selected a house pillar after the nearby natural tree was exhausted");

            // A second natural tree sits well above the NPC, proving the vertical scan is bidirectional.
            BlockPos highTree = new BlockPos(250, 110, 262);
            level.setBlock(highTree.below(), Blocks.DIRT.defaultBlockState(), 3);
            for (int dy = 0; dy < 10; dy++) {
                level.setBlock(highTree.above(dy), Blocks.SPRUCE_LOG.defaultBlockState(), 3);
            }
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) <= 3) {
                        level.setBlock(highTree.offset(dx, 10, dz), Blocks.SPRUCE_LEAVES.defaultBlockState(), 3);
                        level.setBlock(highTree.offset(dx, 11, dz), Blocks.SPRUCE_LEAVES.defaultBlockState(), 3);
                    }
                }
            }
            npc.snapTo(250.5D, 80.0D, 262.5D, 0.0F, 0.0F);
            BlockPos selectedHighTree = LiveNpcBrain.previewNearestLogForTesting(level, npc);
            require(highTree.equals(selectedHighTree),
                    "lumber scan did not find a natural tree above the NPC; selected=" + selectedHighTree);

            profile.profession = "miner";
            profile.equippedTool = "minecraft:iron_pickaxe";

            // The same miner must see exposed ore far above and then far below its current Y.
            BlockPos highOre = new BlockPos(255, 158, 262);
            level.setBlock(highOre, Blocks.IRON_ORE.defaultBlockState(), 3);
            npc.snapTo(250.5D, 100.0D, 262.5D, 0.0F, 0.0F);
            require(highOre.equals(LiveNpcBrain.previewNearestOreForTesting(level, npc, profile)),
                    "miner did not scan upward for exposed iron ore");
            level.setBlock(highOre, Blocks.AIR.defaultBlockState(), 3);

            BlockPos lowOre = new BlockPos(255, 40, 262);
            level.setBlock(lowOre, Blocks.IRON_ORE.defaultBlockState(), 3);
            require(lowOre.equals(LiveNpcBrain.previewNearestOreForTesting(level, npc, profile)),
                    "miner did not scan downward for exposed iron ore");
            level.setBlock(lowOre, Blocks.AIR.defaultBlockState(), 3);

            // Stone gathering used to inspect only eight blocks below and none above.
            BlockPos highStone = new BlockPos(255, 125, 262);
            level.setBlock(highStone, Blocks.STONE.defaultBlockState(), 3);
            require(highStone.equals(LiveNpcBrain.previewNearestStoneForTesting(level, npc)),
                    "resource scan did not find mineable stone above the NPC");
            level.setBlock(highStone, Blocks.AIR.defaultBlockState(), 3);

            npc.snapTo(250.5D, 100.0D, 262.5D, 0.0F, 0.0F);
            BlockPos lowStone = new BlockPos(255, 72, 262);
            level.setBlock(lowStone, Blocks.STONE.defaultBlockState(), 3);
            require(lowStone.equals(LiveNpcBrain.previewNearestStoneForTesting(level, npc)),
                    "resource scan did not find mineable stone below the NPC");

            helper.succeed();
        } finally {
            npc.discard();
            data.profiles.remove(profile.uuid);
            data.changed();
            for (int cx = minChunkX; cx <= maxChunkX; cx++) {
                for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                    level.setChunkForced(cx, cz, false);
                }
            }
        }
    }

    private static void verifyLiveTreeRouteAndHarvest(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        BlockPos origin = new BlockPos(800, 64, 800);
        int minChunkX = (origin.getX() >> 4) - 1;
        int maxChunkX = (origin.getX() >> 4) + 1;
        int minChunkZ = (origin.getZ() >> 4) - 1;
        int maxChunkZ = (origin.getZ() >> 4) + 1;
        // The GameTest marker itself is far outside the survival border. Keep this
        // in-bounds test arena entity-ticking while the real navigation runs.
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
            }
        }
        level.getChunkAt(origin);

        // A broad flat, already-loaded arena with a natural foliage screen. The
        // safety apron prevents long detours from taking the fixture off its platform.
        for (int x = 790; x <= 825; x++) {
            for (int z = 790; z <= 814; z++) {
                level.setBlock(new BlockPos(x, 64, z), Blocks.BEDROCK.defaultBlockState(), 3);
                for (int y = 65; y <= 72; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
        // Two-block-high natural leaves force the NPC to plan a real detour or clear
        // foliage; a path preview without actual movement is not sufficient.
        for (int z = 803; z <= 805; z++) {
            for (int y = 65; y <= 66; y++) {
                level.setBlock(new BlockPos(805, y, z), Blocks.OAK_LEAVES.defaultBlockState(), 3);
            }
        }

        BlockPos trunk = new BlockPos(811, 65, 804);
        // A real multi-block tree: 2x2 trunk, four courses tall, plus connected
        // upper branch logs. The test must wait for every log, not just the first one.
        level.setBlock(trunk.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 3);
        java.util.List<BlockPos> treeLogs = new java.util.ArrayList<>();
        for (int y = 65; y <= 69; y++) {
            for (int dx = 0; dx <= 1; dx++) {
                for (int dz = 0; dz <= 1; dz++) {
                    BlockPos log = trunk.offset(dx, y - trunk.getY(), dz);
                    level.setBlock(log, Blocks.OAK_LOG.defaultBlockState(), 3);
                    treeLogs.add(log);
                }
            }
        }
        for (BlockPos branch : java.util.List.of(trunk.offset(2, 4, 1),
                trunk.offset(2, 4, 2), trunk.offset(-1, 3, 0))) {
            level.setBlock(branch, Blocks.OAK_LOG.defaultBlockState(), 3);
            treeLogs.add(branch);
        }
        for (int dx = -2; dx <= 3; dx++) {
            for (int dz = -2; dz <= 3; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    BlockPos leaf = trunk.offset(dx, 5 + dy, dz);
                    if (!treeLogs.contains(leaf)) {
                        level.setBlock(leaf, Blocks.OAK_LEAVES.defaultBlockState(), 3);
                    }
                }
            }
        }

        SmartPlayerEntity npc = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        require(npc != null, "could not create live tree-route NPC");
        String npcId = "00000000-0000-0000-0000-000000000811";
        npc.setUUID(UUID.fromString(npcId));
        npc.initializeProfile("LiveTreeRouteTest", -1);
        npc.setSmartPlayersEquipmentInitialized(true);
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
        npc.snapTo(802.5D, 65.0D, 804.5D, 0.0F, 0.0F);
        npc.setOnGround(true);

        NpcProfile profile = new NpcProfile(npcId, "LiveTreeRouteTest", -1, 802, 65, 804);
        profile.structureSites.put("gametest_fixture", "true");
        profile.profession = "lumberjack";
        profile.equippedTool = "minecraft:iron_axe";
        profile.homeBuilt = true;
        profile.homeFurnished = true;
        profile.homeDimensionId = level.dimension().identifier().toString();
        profile.dimensionId = level.dimension().identifier().toString();
        profile.strategicGoal = NpcStrategicPlanner.GOAL_IRON_ARMOR;
        profile.hunger = 100;
        profile.health = 20;
        profile.addItem("minecraft:bread", 8);
        data.profiles.put(profile.uuid, profile);
        data.changed();
        require(level.addFreshEntity(npc), "server rejected live tree-route NPC");

        NpcStrategicPlanner.refresh(profile, level.getGameTime());
        require(treeLogs.stream().allMatch(pos -> level.getBlockState(pos).is(Blocks.OAK_LOG)),
                "multi-block tree fixture was not fully generated");
        require(level.hasChunkAt(trunk) && level.getBlockState(trunk).is(Blocks.OAK_LOG),
                "live tree fixture is not a loaded oak trunk: loaded=" + level.hasChunkAt(trunk)
                        + ", state=" + level.getBlockState(trunk)
                        + ", dimension=" + level.dimension().identifier());
        require(NpcDimensionPolicy.withinTravelBounds(level.dimension().identifier().toString(),
                        trunk.getX(), trunk.getZ()),
                "live tree fixture lies outside NPC travel bounds");
        require(NpcStrategicPlanner.needsWoodForPickaxe(profile),
                "live test profile does not actually need wood: goal=" + profile.strategicGoal
                        + ", missingIron=" + dev.shuterok.smartplayers.sim.NpcArmorCrafting.missingIronIngots(profile)
                        + ", pickaxe1=" + dev.shuterok.smartplayers.sim.NpcToolCrafting.hasPickaxeAtTier(profile, 1)
                        + ", pickaxe2=" + dev.shuterok.smartplayers.sim.NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                        + ", tool=" + profile.equippedTool);
        BlockPos scannedTree = LiveNpcBrain.previewNearestLogForTesting(level, npc);
        require(trunk.equals(scannedTree),
                "live tree scan did not select the visible nearby trunk: scanned=" + scannedTree
                        + ", expected=" + trunk + ", npc=" + npc.blockPosition()
                        + ", dimension=" + level.dimension().identifier()
                        + ", travelBounds=" + NpcDimensionPolicy.withinTravelBounds(
                                level.dimension().identifier().toString(), trunk.getX(), trunk.getZ()));

        NpcPathfindingEngine.RouteStep firstTreeStep =
                NpcPathfindingEngine.previewNextStep(level, npc, profile, trunk);
        require(firstTreeStep != null,
                "live A* could not produce its first physical tree-approach step: npc="
                        + npc.blockPosition() + ", target=" + trunk
                        + ", startFloor=" + level.getBlockState(npc.blockPosition().below())
                        + ", targetFloor=" + level.getBlockState(trunk.below())
                        + ", loaded=" + level.hasChunkAt(trunk)
                        + ", diagnostics=" + NpcPathfindingEngine.diagnoseForwardWaypointsForTesting(
                                level, npc, trunk));
        var vanillaFirstPath = npc.getNavigation().createPath(firstTreeStep.destination(), 0);
        require(vanillaFirstPath != null && vanillaFirstPath.canReach(),
                "vanilla PathNavigation cannot execute the local A* first step: step=" + firstTreeStep
                        + ", candidatePath=" + (vanillaFirstPath == null ? "null"
                                : "nodes=" + vanillaFirstPath.getNodeCount()
                                        + ",reachable=" + vanillaFirstPath.canReach())
                        + ", npc=" + npc.blockPosition()
                        + ", destinationState=" + level.getBlockState(firstTreeStep.destination())
                        + ", destinationFloor=" + level.getBlockState(firstTreeStep.destination().below()));

        double startDistance = npc.distanceToSqr(
                trunk.getX() + 0.5D, trunk.getY() + 0.5D, trunk.getZ() + 0.5D);
        double[] closestDistance = {startDistance};
        long startTick = level.getGameTime();
        helper.runAfterDelay(10, () -> pollLiveTreeRoute(
                helper, level, data, npc, profile, trunk, treeLogs, startTick, closestDistance));
    }

    private static void verifyTreeHarvestSessionSafety(GameTestHelper helper) {
        ServerLevel overworld = helper.getLevel();
        BlockPos unloadedLog = new BlockPos(30_000, 70, 30_000);
        require(!overworld.hasChunkAt(unloadedLog),
                "tree-session timeout fixture unexpectedly has a loaded remote chunk");

        NpcProfile stale = new NpcProfile(
                "00000000-0000-0000-0000-000000000852", "Stale Tree Session", -1, 0, 64, 0);
        stale.treeHarvestActive = true;
        stale.treeHarvestRootX = unloadedLog.getX();
        stale.treeHarvestRootY = unloadedLog.getY();
        stale.treeHarvestRootZ = unloadedLog.getZ();
        stale.treeHarvestDimensionId = overworld.dimension().identifier().toString();
        stale.treeHarvestLastProgressTick = overworld.getGameTime() - 3_000L;
        stale.treeHarvestQueue.add(unloadedLog.asLong());
        require(NpcTreeHarvestSession.peek(overworld, stale) == null,
                "stale tree session unexpectedly exposed an unloaded log");
        require(!stale.treeHarvestActive && stale.treeHarvestQueue.isEmpty(),
                "tree session did not release its objective after a prolonged unloaded wait");

        ServerLevel nether = NpcDimensionPolicy.resolveLevel(
                overworld.getServer(), NpcDimensionPolicy.NETHER);
        require(nether != null, "Nether was unavailable for tree-session dimension test");
        NpcProfile traveller = new NpcProfile(
                "00000000-0000-0000-0000-000000000853", "Dimension Traveller", -1, 0, 64, 0);
        traveller.treeHarvestActive = true;
        traveller.treeHarvestDimensionId = NpcDimensionPolicy.OVERWORLD;
        traveller.treeHarvestQueue.add(new BlockPos(0, 64, 0).asLong());
        NpcTreeHarvestSession.ensureDimension(nether, traveller);
        require(!traveller.treeHarvestActive && traveller.treeHarvestQueue.isEmpty(),
                "tree harvest queue leaked into a different dimension");

        helper.succeed();
    }

    private static void pollLiveTreeRoute(GameTestHelper helper, ServerLevel level,
                                          SmartPlayersSavedData data, SmartPlayerEntity npc,
                                          NpcProfile profile, BlockPos trunk,
                                          java.util.List<BlockPos> treeLogs, long startTick,
                                          double[] closestDistance) {
        require(npc.isAlive() && !npc.isRemoved(),
                "live tree-route NPC was removed before reaching its target; position=" + npc.position()
                        + ", block=" + npc.blockPosition()
                        + ", floorAtCurrentY64=" + level.getBlockState(
                                new BlockPos(npc.blockPosition().getX(), 64, npc.blockPosition().getZ()))
                        + ", floorBelow=" + level.getBlockState(npc.blockPosition().below())
                        + ", activeTask=" + profile.activeTask
                        + ", lastAction=" + profile.lastAction
                        + ", treeActive=" + profile.treeHarvestActive
                        + ", treeRemaining=" + NpcTreeHarvestSession.remaining(profile)
                        + ", targetLog=" + npc.getTargetLog());
        double distance = npc.distanceToSqr(
                trunk.getX() + 0.5D, trunk.getY() + 0.5D, trunk.getZ() + 0.5D);
        closestDistance[0] = Math.min(closestDistance[0], distance);

        boolean entireTreeCleared = treeLogs.stream()
                .allMatch(log -> level.getBlockState(log).isAir());
        if (entireTreeCleared) {
            require(closestDistance[0] <= 3.0D,
                    "tree was harvested without the NPC physically approaching it; closestDistanceSquared="
                            + closestDistance[0]);
            require(npc.position().distanceToSqr(802.5D, 65.0D, 804.5D) >= 9.0D,
                    "NPC harvested the target without leaving its starting area");
            int harvestedLogs = profile.countItem("minecraft:oak_log");
            int processedPlanks = profile.countItem("minecraft:oak_planks");
            require(harvestedLogs > 0 || processedPlanks >= 4,
                    "NPC reached and broke the tree but did not retain its wood output; logs="
                            + harvestedLogs + ", planks=" + processedPlanks
                            + ", inventory=" + profile.inventory + ", action=" + profile.lastAction);
            require(!profile.treeHarvestActive && NpcTreeHarvestSession.remaining(profile) == 0,
                    "NPC removed every tree log but left the harvesting session active: "
                            + profile.treeHarvestQueue);
            npc.getNavigation().stop();
            npc.discard();
            data.profiles.remove(profile.uuid);
            data.changed();
            for (int cx = (800 >> 4) - 1; cx <= (800 >> 4) + 1; cx++) {
                for (int cz = (800 >> 4) - 1; cz <= (800 >> 4) + 1; cz++) {
                    level.setChunkForced(cx, cz, false);
                }
            }
            helper.succeed();
            return;
        }

        long elapsed = level.getGameTime() - startTick;
        if (elapsed >= 3_600L) {
            var path = npc.getNavigation().getPath();
            var diagnosticStep = NpcPathfindingEngine.previewNextStep(level, npc, profile, trunk);
            var diagnosticVanillaPath = diagnosticStep == null ? null
                    : npc.getNavigation().createPath(diagnosticStep.destination(), 0);
            String vanillaPathSummary = diagnosticVanillaPath == null ? "null"
                    : "nodes=" + diagnosticVanillaPath.getNodeCount()
                            + ",reachable=" + diagnosticVanillaPath.canReach();
            throw new IllegalStateException("NPC failed to walk to and harvest the nearby tree after "
                    + elapsed + " ticks; startDistanceSquared="
                    + npc.position().distanceToSqr(802.5D, 65.0D, 804.5D)
                    + ", bestTreeDistanceSquared=" + closestDistance[0]
                    + ", currentTreeDistanceSquared=" + distance
                    + ", targetLog=" + npc.getTargetLog()
                    + ", path=" + (path == null ? "null"
                            : path.getTarget() + ",done=" + npc.getNavigation().isDone())
                    + ", activeTask=" + profile.activeTask
                    + ", strategicGoal=" + profile.strategicGoal
                    + ", needsWoodForPickaxe=" + NpcStrategicPlanner.needsWoodForPickaxe(profile)
                    + ", hasPickaxe=" + dev.shuterok.smartplayers.sim.NpcToolCrafting.hasPickaxeAtTier(profile, 1)
                    + ", tool=" + profile.equippedTool
                    + ", nextResourceSearch=" + npc.getNextResourceSearch()
                    + ", rejectedTree=" + npc.isRejectedTargetLog(trunk, level.getGameTime())
                    + ", lastNavigationFailure=" + npc.getLastNavigationFailure()
                    + ", routePreview=" + NpcPathfindingEngine.previewNextStep(level, npc, profile, trunk)
                    + ", vanillaPathPreview=" + vanillaPathSummary
                    + ", profession=" + profile.profession
                    + ", lastAction=" + profile.lastAction
                    + ", oakLogs=" + profile.countItem("minecraft:oak_log")
                    + ", trunk=" + level.getBlockState(trunk)
                    + ", remainingTreeLogs=" + NpcTreeHarvestSession.remaining(profile)
                    + ", treeQueue=" + profile.treeHarvestQueue
                    + ", dimension=" + level.dimension().identifier());
        }
        helper.runAfterDelay(10, () -> pollLiveTreeRoute(
                helper, level, data, npc, profile, trunk, treeLogs, startTick, closestDistance));
    }

    private static boolean isGameTestFixtureProfile(NpcProfile profile) {
        return profile != null && profile.structureSites != null
                && "true".equals(profile.structureSites.get("gametest_fixture"));
    }

    private static long worldNpcProfileCount(SmartPlayersSavedData data) {
        return data == null ? 0L : data.profiles.values().stream()
                .filter(profile -> !isGameTestFixtureProfile(profile)).count();
    }

    private static long gameTestFixtureCount(SmartPlayersSavedData data) {
        return data == null ? 0L : data.profiles.values().stream()
                .filter(ModGameTests::isGameTestFixtureProfile).count();
    }

    private static int[] forceGameTestArea(ServerLevel level, BlockPos center) {
        int minChunkX = (center.getX() >> 4) - 1;
        int maxChunkX = (center.getX() >> 4) + 1;
        int minChunkZ = (center.getZ() >> 4) - 1;
        int maxChunkZ = (center.getZ() >> 4) + 1;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                level.setChunkForced(cx, cz, true);
                level.getChunkAt(new ChunkPos(cx, cz).getWorldPosition());
            }
        }
        return new int[]{minChunkX, maxChunkX, minChunkZ, maxChunkZ};
    }

    private static void releaseGameTestArea(ServerLevel level, int[] chunks) {
        if (level == null || chunks == null || chunks.length != 4) return;
        for (int cx = chunks[0]; cx <= chunks[1]; cx++) {
            for (int cz = chunks[2]; cz <= chunks[3]; cz++) {
                level.setChunkForced(cx, cz, false);
            }
        }
    }

    private static int countContainerItem(net.minecraft.world.Container container,
                                          net.minecraft.world.item.Item item) {
        if (container == null || item == null) return 0;
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) count += stack.getCount();
        }
        return count;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
