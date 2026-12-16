package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.ai.NpcTaskPlanner;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import dev.shuterok.smartplayers.ai.NpcTreeHarvestSession;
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

public final class NpcSimulation {
    public static final int NPC_COUNT = 100;
    public static final int WORLD_SIZE = WorldBoundaryWalls.WORLD_SIZE;
    public static final int MIN_TRAVEL_COORD = WorldBoundaryWalls.MIN_TRAVEL_BLOCK;
    public static final int MAX_TRAVEL_COORD = WorldBoundaryWalls.MAX_TRAVEL_BLOCK;
    private static final String[] FIRST_NAMES = {
            "Alex", "Steve", "Sam", "Taylor", "Morgan", "Jordan", "Casey", "Riley", "Jamie", "Avery",
            "Drew", "Robin", "Cameron", "Logan", "Quinn", "Charlie", "Sky", "Rowan", "Elliot", "Kai",
            "Noah", "Mason", "Lucas", "Ethan", "Liam", "Mia", "Ella", "Aria", "Zoe", "Ivy",
            "Finn", "Theo", "Leo", "Ezra", "Nico", "Ash", "Max", "Blake", "Reese", "Jules"
    };
    private static final String[] LAST_NAMES = {
            "Miner", "Oak", "Stone", "River", "Craft", "Birch", "Redstone", "Pine", "Cave", "Dawn",
            "Wolf", "Fox", "Hill", "Frost", "Ember", "Moss", "Flint", "Vale", "Reed", "North"
    };

    private NpcSimulation() {
    }

    public static void initializeWorld(MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        // The border is 1000 blocks from spawn on each X/Z axis: 2000 x 2000 total.
        WorldBoundaryWalls.configureWorldBorders(server.getAllLevels());

        SmartPlayersSavedData data = SmartPlayersSavedData.get(server);
        if (data.populationCreated) {
            if (!data.npcClansSeeded) {
                NpcClanEngine.seedInitialClans(data,
                        RandomSource.create(overworld.getSeed() ^ 0xC1A4L), overworld.getGameTime());
            }
            migrateProfessions(data);
            migrateBiomeSnapshots(overworld, data);
            materializeNearby(overworld, data);
            return;
        }

        // Initial coordinates are independent random samples. Y is resolved only after a chunk is already loaded.
        RandomSource random = RandomSource.create(overworld.getSeed() ^ 0x1005A47L);
        List<Integer> groups = createRandomGroups(random);
        Set<String> usedNames = new HashSet<>();

        for (int i = 0; i < NPC_COUNT; i++) {
            int spawnWidth = MAX_TRAVEL_COORD - MIN_TRAVEL_COORD + 1;
            int x = MIN_TRAVEL_COORD + random.nextInt(spawnWidth);
            int z = MIN_TRAVEL_COORD + random.nextInt(spawnWidth);
            String name = createName(random, i, usedNames);
            UUID uuid = UUID.randomUUID();

            NpcProfile profile = new NpcProfile(
                    uuid.toString(), name, groups.get(i), x, 64, z
            );
            profile.biomeId = biomeIdAt(overworld, x, 64, z);
            profile.profession = chooseProfession(random);
            profile.lastAction = "spawned as " + profile.profession;
            data.profiles.put(profile.uuid, profile);
        }

        data.populationCreated = true;
        NpcClanEngine.seedInitialClans(data,
                RandomSource.create(overworld.getSeed() ^ 0xC1A4L), overworld.getGameTime());
        data.changed();
        SmartPlayersMod.LOGGER.info("Created {} independent Smart Players at random seed-based locations.", NPC_COUNT);
        materializeNearby(overworld, data);
    }

    private static String chooseProfession(RandomSource random) {
        int value = random.nextInt(100);
        if (value < 25) return "lumberjack";
        if (value < 45) return "miner";
        if (value < 65) return "farmer";
        if (value < 80) return "hunter";
        if (value < 90) return "builder";
        return "trader";
    }

    private static void migrateBiomeSnapshots(ServerLevel level, SmartPlayersSavedData data) {
        boolean changed = false;
        for (NpcProfile profile : data.profiles.values()) {
            if (profile.biomeId != null && !profile.biomeId.isBlank()) continue;
            profile.biomeId = biomeIdAt(level, profile.x, profile.y, profile.z);
            changed = true;
        }
        if (changed) data.changed();
    }

    private static String biomeIdAt(ServerLevel level, int x, int y, int z) {
        var biome = level.getUncachedBiome(x, y, z);
        return biome.unwrapKey()
                .map(key -> key.identifier().toString())
                .orElse("minecraft:plains");
    }

    private static void migrateProfessions(SmartPlayersSavedData data) {
        boolean changed = false;
        for (NpcProfile profile : data.profiles.values()) {
            if (NpcProfile.isProfession(profile.profession)) continue;
            int value = Math.floorMod(profile.uuid.hashCode(), 100);
            profile.profession = value < 25 ? "lumberjack"
                    : value < 45 ? "miner"
                    : value < 65 ? "farmer"
                    : value < 80 ? "hunter"
                    : value < 90 ? "builder" : "trader";
            changed = true;
        }
        if (changed) data.changed();
    }

    private static List<Integer> createRandomGroups(RandomSource random) {
        List<Integer> assignment = new ArrayList<>(Collections.nCopies(NPC_COUNT, -1));
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < NPC_COUNT; i++) order.add(i);
        Collections.shuffle(order, new java.util.Random(random.nextLong()));

        int cursor = 0;
        int nextGroup = 0;
        while (cursor < order.size()) {
            int remaining = order.size() - cursor;
            if (remaining == 1 || random.nextInt(100) < 28) {
                assignment.set(order.get(cursor++), -1);
                continue;
            }

            int size = Math.min(remaining, 2 + random.nextInt(4));
            for (int n = 0; n < size; n++) assignment.set(order.get(cursor++), nextGroup);
            nextGroup++;
        }
        return assignment;
    }

    private static String createName(RandomSource random, int index, Set<String> used) {
        String base = FIRST_NAMES[random.nextInt(FIRST_NAMES.length)]
                + LAST_NAMES[random.nextInt(LAST_NAMES.length)];
        String candidate = base;
        int suffix = 2;
        while (!used.add(candidate)) candidate = base + suffix++;
        return candidate;
    }

    public static void tick(MinecraftServer server, long tick) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(server);
        ServerLevel overworld = server.overworld();
        NpcClanEngine.tick(server, tick);
        NpcClanEngine.buildRelationships(data, tick);
        NpcGroupEngine.tick(data, tick);

        if (tick % 20L == 0L) {
            NpcRespawnManager.tick(data, tick);
            for (ServerLevel dimension : server.getAllLevels()) {
                materializeNearby(dimension, data);
            }
        }
        if (tick % 1200L == 0L) NpcMarketplace.tick(overworld, data);
        if (tick % 20L == 0L) NpcAchievements.tick(server, data);
        for (ServerLevel dimension : server.getAllLevels()) {
            NpcCombatSimulator.tick(dimension, data, tick);
        }

        if (data.profiles.isEmpty() || tick % 5L != 0L) return;

        List<NpcProfile> profiles = new ArrayList<>(data.profiles.values());
        int count = Math.min(5, profiles.size());
        for (int i = 0; i < count; i++) {
            int index = Math.floorMod(data.offlineCursor++, profiles.size());
            NpcProfile profile = profiles.get(index);
            if (profile.alive) {
                ServerLevel liveLevel = NpcDimensionPolicy.findLiveEntityLevel(server, profile.uuid);
                ServerLevel profileLevel = liveLevel != null
                        ? liveLevel : NpcDimensionPolicy.resolveLevel(server, profile.dimensionId);
                if (profileLevel != null) {
                    if (liveLevel != null) {
                        profile.dimensionId = profileLevel.dimension().identifier().toString();
                    }
                    advance(profileLevel, data, profile);
                }
            }
        }
        data.changed();
    }

    private static void materializeNearby(ServerLevel level, SmartPlayersSavedData data) {
        String currentDimension = level.dimension().identifier().toString();
        for (NpcProfile profile : data.profiles.values()) {
            if (profile.pendingDeathDrops
                    && NpcDimensionPolicy.sameDimension(profile.deathDimensionId, currentDimension)) {
                materializePendingDeathLoot(level, data, profile);
            }
            if (!profile.alive) continue;

            UUID npcUuid;
            try {
                npcUuid = UUID.fromString(profile.uuid);
            } catch (IllegalArgumentException exception) {
                data.markNpcDead(profile.uuid, "invalid UUID", level.getGameTime());
                continue;
            }

            // Vanilla portal handling owns live entities. Discover them across dimensions
            // without asking Minecraft to load an entity's old or destination chunk.
            ServerLevel liveLevel = NpcDimensionPolicy.findLiveEntityLevel(level.getServer(), profile.uuid);
            if (liveLevel != null) {
                profile.dimensionId = liveLevel.dimension().identifier().toString();
                var liveEntity = liveLevel.getEntity(npcUuid);
                if (liveEntity != null) {
                    profile.x = liveEntity.blockPosition().getX();
                    profile.y = liveEntity.blockPosition().getY();
                    profile.z = liveEntity.blockPosition().getZ();
                }
                continue;
            }

            String normalizedDimension = NpcDimensionPolicy.normalizeDimensionId(profile.dimensionId);
            if (!normalizedDimension.equals(profile.dimensionId)) {
                profile.dimensionId = normalizedDimension;
                data.changed();
            }
            if (!NpcDimensionPolicy.sameDimension(profile.dimensionId, currentDimension)) continue;

            // Homes, settlement facilities and construction sites stay in their home dimension.
            if (NpcDimensionPolicy.sameDimension(profile.homeDimensionId, currentDimension)) {
                if (profile.virtualHomePending) {
                    BlockPos homeProbe = new BlockPos(profile.homeX, profile.homeY, profile.homeZ);
                    if (level.hasChunkAt(homeProbe)
                            && NpcHouseBuilder.materializeVirtualHome(level, profile)) {
                        data.changed();
                    }
                }
                if (NpcSettlementBuilder.materializePending(level, profile)) {
                    data.changed();
                }
            }

            profile.x = NpcDimensionPolicy.clampCoordinate(currentDimension, profile.x);
            profile.z = NpcDimensionPolicy.clampCoordinate(currentDimension, profile.z);
            BlockPos pos = findSafeSpawnPosition(level, profile.x, profile.y, profile.z);
            if (pos == null) continue;
            profile.x = pos.getX();
            profile.y = pos.getY();
            profile.z = pos.getZ();

            boolean nearPlayer = level.players().stream().anyMatch(player ->
                    player.blockPosition().distSqr(pos) <= 64.0D * 64.0D);
            if (!nearPlayer) continue;

            spawnNpcAt(level, profile, npcUuid, pos);
        }
    }

    /**
     * Materializes a living NPC profile in an already-loaded safe position.
     * Returns null when the profile is dead, its chunk is unavailable, or its UUID is already present.
     */
    public static SmartPlayerEntity materializeNpcEntity(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.alive || profile.uuid == null) {
            if (profile != null) profile.lastAction = "materialization rejected: profile is not alive or has no UUID";
            return null;
        }
        if (!NpcDimensionPolicy.sameDimension(profile.dimensionId,
                level.dimension().identifier().toString())) {
            profile.lastAction = "materialization deferred: profile belongs to another dimension";
            return null;
        }
        UUID npcUuid;
        try {
            npcUuid = UUID.fromString(profile.uuid);
        } catch (IllegalArgumentException exception) {
            profile.lastAction = "materialization rejected: invalid NPC UUID";
            return null;
        }
        if (level.getEntity(npcUuid) != null) {
            profile.lastAction = "materialization skipped: NPC UUID already exists in this level";
            return null;
        }
        BlockPos pos = findSafeSpawnPosition(level, profile.x, profile.y, profile.z);
        if (pos == null) {
            profile.lastAction = "materialization deferred: no safe position in already-loaded chunks";
            return null;
        }
        return spawnNpcAt(level, profile, npcUuid, pos);
    }

    private static SmartPlayerEntity spawnNpcAt(ServerLevel level, NpcProfile profile,
                                                 UUID npcUuid, BlockPos pos) {
        if (level.getEntity(npcUuid) != null) {
            profile.lastAction = "materialization skipped: NPC UUID became occupied";
            return null;
        }
        SmartPlayerEntity entity = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
        if (entity == null) {
            profile.lastAction = "materialization failed: registered entity factory returned null";
            return null;
        }
        profile.x = pos.getX();
        profile.y = pos.getY();
        profile.z = pos.getZ();
        profile.dimensionId = level.dimension().identifier().toString();
        entity.setUUID(npcUuid);
        entity.initializeProfile(profile.name, profile.groupId);
        entity.snapTo(profile.x + 0.5D, profile.y, profile.z + 0.5D, 0.0F, 0.0F);
        entity.setHealth(Math.max(1.0F, Math.min(20.0F, profile.health)));
        LiveNpcBrain.restoreEquipment(entity, profile);
        if (!level.addFreshEntity(entity)) {
            profile.lastAction = "materialization failed: ServerLevel rejected the entity at " + pos;
            return null;
        }
        profile.lastAction = "materialized " + profile.name + " at " + pos;
        return entity;
    }

    /** Finds a safe spawn only in chunks which are already naturally loaded. */
    private static BlockPos findSafeSpawnPosition(ServerLevel level, int centerX, int referenceY, int centerZ) {
        int[][] offsets = {
                {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                {1, 1}, {-1, 1}, {1, -1}, {-1, -1},
                {2, 0}, {-2, 0}, {0, 2}, {0, -2},
                {2, 1}, {-2, 1}, {2, -1}, {-2, -1},
                {1, 2}, {-1, 2}, {1, -2}, {-1, -2}
        };
        for (int[] offset : offsets) {
            int x = centerX + offset[0];
            int z = centerZ + offset[1];
            BlockPos probe = new BlockPos(x, referenceY, z);
            if (!level.getWorldBorder().isWithinBounds(probe) || !level.hasChunkAt(probe)) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            BlockPos feet = new BlockPos(x, y, z);
            BlockPos head = feet.above();
            BlockPos floor = feet.below();
            if (!level.hasChunkAt(head) || !level.hasChunkAt(floor)) continue;
            if (!level.getBlockState(feet).isAir() || !level.getBlockState(head).isAir()) continue;
            BlockState ground = level.getBlockState(floor);
            if (ground.isAir() || !ground.getFluidState().isEmpty()
                    || ground.is(Blocks.MAGMA_BLOCK) || ground.is(Blocks.CAMPFIRE)
                    || ground.is(Blocks.SOUL_CAMPFIRE) || ground.is(Blocks.CACTUS)
                    || !level.getFluidState(feet).isEmpty()) continue;
            return feet;
        }
        return null;
    }

    public static void materializePendingDeathLoot(ServerLevel level, SmartPlayersSavedData data,
                                                     NpcProfile profile) {
        if (level == null || data == null || profile == null || !profile.pendingDeathDrops) return;
        BlockPos savedPosition = new BlockPos(profile.deathX, profile.deathY, profile.deathZ);
        // Keep the old-life drop queue independent from the respawned NPC's new inventory.
        if (!level.hasChunkAt(savedPosition)) return;

        int dropY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, profile.deathX, profile.deathZ);
        double dropX = profile.deathX + 0.5D;
        double dropZ = profile.deathZ + 0.5D;
        for (var entry : new ArrayList<>(profile.pendingDeathInventory.entrySet())) {
            Item item;
            try {
                item = BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(entry.getKey()));
            } catch (RuntimeException exception) {
                // A missing mod/item registry entry is not permission to delete old-life loot.
                data.changed();
                return;
            }
            if (item == net.minecraft.world.item.Items.AIR) {
                data.changed();
                return;
            }
            int remaining = Math.max(0, entry.getValue() == null ? 0 : entry.getValue());
            int stackLimit = Math.max(1, new net.minecraft.world.item.ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                net.minecraft.world.entity.item.ItemEntity drop =
                        new net.minecraft.world.entity.item.ItemEntity(level, dropX, dropY + 0.25D,
                                dropZ, new net.minecraft.world.item.ItemStack(item, count));
                drop.setDefaultPickUpDelay();
                if (!level.addFreshEntity(drop)) {
                    // A blocked border or entity-cap rejection must not silently destroy old-life loot.
                    profile.pendingDeathInventory.put(entry.getKey(), remaining);
                    data.changed();
                    return;
                }
                remaining -= count;
                data.changed(); // persist partial progress so a crash cannot duplicate already spawned stacks
            }
            profile.pendingDeathInventory.remove(entry.getKey());
            data.changed();
        }

        if (profile.pendingDeathTool != null && !profile.pendingDeathTool.isBlank()) {
            try {
                boolean hasComponentPayload = profile.pendingDeathToolData != null
                        && !profile.pendingDeathToolData.isBlank();
                net.minecraft.world.item.ItemStack toolStack = hasComponentPayload
                        ? new dev.shuterok.smartplayers.data.NpcStoredStack(profile.pendingDeathTool, 1,
                                profile.pendingDeathToolData, profile.pendingDeathToolDamage)
                                .toItemStack(level.registryAccess())
                        : net.minecraft.world.item.ItemStack.EMPTY;
                // Never downgrade or delete a component-bearing tool if a registry codec
                // cannot decode it yet. Retry it after the required registries are available.
                if (hasComponentPayload && toolStack.isEmpty()) {
                    data.changed();
                    return;
                }
                if (!hasComponentPayload) {
                    Item item = BuiltInRegistries.ITEM.getValue(
                            net.minecraft.resources.Identifier.parse(profile.pendingDeathTool));
                    if (item == net.minecraft.world.item.Items.AIR) {
                        data.changed();
                        return;
                    }
                    toolStack = new net.minecraft.world.item.ItemStack(item);
                    if (toolStack.getMaxDamage() > 0) {
                        toolStack.setDamageValue(Math.min(toolStack.getMaxDamage() - 1,
                                Math.max(0, profile.pendingDeathToolDamage)));
                    }
                }
                net.minecraft.world.entity.item.ItemEntity drop =
                        new net.minecraft.world.entity.item.ItemEntity(level, dropX, dropY + 0.25D,
                                dropZ, toolStack);
                drop.setDefaultPickUpDelay();
                if (!level.addFreshEntity(drop)) {
                    data.changed();
                    return;
                }
            } catch (RuntimeException ignored) {
                data.changed();
                return;
            }
            profile.pendingDeathTool = "";
            profile.pendingDeathToolData = "";
            profile.pendingDeathToolDamage = 0;
            data.changed();
        }
        if (profile.pendingDeathInventoryStacks != null) {
            for (var stored : new ArrayList<>(profile.pendingDeathInventoryStacks)) {
                if (stored == null || !stored.isValid()) {
                    profile.pendingDeathInventoryStacks.remove(stored);
                    data.changed();
                    continue;
                }
                var stack = stored.toItemStack(level.registryAccess());
                if (stack.isEmpty()) {
                    // Preserve undecodable component stacks (for example an item whose
                    // addon registry has not loaded yet); do not silently discard them.
                    data.changed();
                    return;
                }
                net.minecraft.world.entity.item.ItemEntity drop =
                        new net.minecraft.world.entity.item.ItemEntity(level, dropX, dropY + 0.25D,
                                dropZ, stack);
                drop.setDefaultPickUpDelay();
                if (!level.addFreshEntity(drop)) {
                    data.changed();
                    return;
                }
                profile.pendingDeathInventoryStacks.remove(stored);
                data.changed();
            }
        }
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "helmet")) {
            data.changed();
            return;
        }
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "chestplate")) {
            data.changed();
            return;
        }
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "leggings")) {
            data.changed();
            return;
        }
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "boots")) {
            data.changed();
            return;
        }

        profile.pendingDeathDrops = false;
        profile.pendingDeathInventory.clear();
        profile.lastAction = "dropped inventory at death location";
        data.changed();
    }

    private static boolean dropPendingArmor(ServerLevel level, double x, double y, double z,
                                             NpcProfile profile, String slot) {
        String itemId = switch (slot) {
            case "helmet" -> profile.pendingDeathHelmet;
            case "chestplate" -> profile.pendingDeathChestplate;
            case "leggings" -> profile.pendingDeathLeggings;
            case "boots" -> profile.pendingDeathBoots;
            default -> "";
        };
        String payload = switch (slot) {
            case "helmet" -> profile.pendingDeathHelmetData;
            case "chestplate" -> profile.pendingDeathChestplateData;
            case "leggings" -> profile.pendingDeathLeggingsData;
            case "boots" -> profile.pendingDeathBootsData;
            default -> "";
        };
        int damage = switch (slot) {
            case "helmet" -> profile.pendingDeathHelmetDamage;
            case "chestplate" -> profile.pendingDeathChestplateDamage;
            case "leggings" -> profile.pendingDeathLeggingsDamage;
            case "boots" -> profile.pendingDeathBootsDamage;
            default -> 0;
        };
        if (itemId != null && !itemId.isBlank()) {
            ItemStack stack;
            if (payload != null && !payload.isBlank()) {
                stack = new NpcStoredStack(itemId, 1, payload, damage).toItemStack(level.registryAccess());
                // Keep the original component data in the death queue until it can decode.
                if (stack.isEmpty()) return false;
            } else {
                Item item;
                try {
                    item = BuiltInRegistries.ITEM.getValue(
                            net.minecraft.resources.Identifier.parse(itemId));
                } catch (RuntimeException exception) {
                    return false;
                }
                if (item == net.minecraft.world.item.Items.AIR) return false;
                stack = new ItemStack(item);
                if (stack.getMaxDamage() > 0) {
                    stack.setDamageValue(Math.min(stack.getMaxDamage() - 1, Math.max(0, damage)));
                }
            }
            net.minecraft.world.entity.item.ItemEntity drop =
                    new net.minecraft.world.entity.item.ItemEntity(level, x, y, z, stack);
            drop.setDefaultPickUpDelay();
            if (!level.addFreshEntity(drop)) return false;
        }
        switch (slot) {
            case "helmet" -> {
                profile.pendingDeathHelmet = "";
                profile.pendingDeathHelmetData = "";
                profile.pendingDeathHelmetDamage = 0;
            }
            case "chestplate" -> {
                profile.pendingDeathChestplate = "";
                profile.pendingDeathChestplateData = "";
                profile.pendingDeathChestplateDamage = 0;
            }
            case "leggings" -> {
                profile.pendingDeathLeggings = "";
                profile.pendingDeathLeggingsData = "";
                profile.pendingDeathLeggingsDamage = 0;
            }
            case "boots" -> {
                profile.pendingDeathBoots = "";
                profile.pendingDeathBootsData = "";
                profile.pendingDeathBootsDamage = 0;
            }
            default -> { }
        }
        return true;
    }

    private static void advance(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        SmartPlayerEntity live = null;
        try {
            var found = level.getEntity(UUID.fromString(profile.uuid));
            if (found instanceof SmartPlayerEntity smartPlayer) live = smartPlayer;
        } catch (IllegalArgumentException ignored) {
            data.markNpcDead(profile.uuid, "invalid UUID", level.getGameTime());
            return;
        }

        // Synthetic GameTest profiles are marked explicitly by the test fixtures.
        // Keep their live entities in the ticking simulation so integration tests can
        // exercise real navigation/physics without a connected player nearby. Normal
        // production NPCs never carry this marker and retain the regular off-screen path.
        if (profile.structureSites != null
                && "true".equals(profile.structureSites.get("gametest_fixture"))) {
            if (live != null) {
                profile.dimensionId = level.dimension().identifier().toString();
                profile.x = live.blockPosition().getX();
                profile.y = live.blockPosition().getY();
                profile.z = live.blockPosition().getZ();
                profile.health = Math.max(0, Math.min(20, Math.round(live.getHealth())));
            }
            profile.lastSimTick = level.getGameTime();
            return;
        }

        boolean requiresPhysicalPresence = NpcNetherExpedition.requiresPhysicalPresence(profile);
        if (live != null) {
            profile.dimensionId = level.dimension().identifier().toString();
            profile.x = live.blockPosition().getX();
            profile.y = live.blockPosition().getY();
            profile.z = live.blockPosition().getZ();
            profile.health = Math.max(0, Math.min(20, Math.round(live.getHealth())));

            SmartPlayerEntity activeNpc = live;
            boolean nearActivePlayer = level.players().stream().anyMatch(player ->
                    player.distanceToSqr(activeNpc) <= 64.0D * 64.0D);
            if (nearActivePlayer || requiresPhysicalPresence) {
                // Real portal placement, vanilla portal travel and structure loot require
                // the live entity. Do not discard it merely because a player walked away.
                profile.lastSimTick = level.getGameTime();
                return;
            }

            // A live tree queue owns concrete block positions in a loaded world.
            // Once the entity is dematerialized, release that local job before virtual
            // travel changes its coordinates; the NPC can discover another tree later.
            NpcTreeHarvestSession.clear(profile);
            live.setTargetLog(null);
            // Ordinary life simulation resumes virtually outside the active-player radius.
            live.discard();
        }

        long now = level.getGameTime();
        BlockPos savedPosition = new BlockPos(profile.x, profile.y, profile.z);
        NpcLootCollection.materializePendingDrops(level, savedPosition, profile, data);
        if (requiresPhysicalPresence) {
            BlockPos physicalPosition = new BlockPos(profile.x, profile.y, profile.z);
            if (level.hasChunkAt(physicalPosition)) {
                SmartPlayerEntity materialized = materializeNpcEntity(level, profile);
                if (materialized != null) {
                    profile.lastSimTick = now;
                    return;
                }
            }
            // No forced chunk loading and no virtual portal/dimension changes. If the
            // original chunk is naturally unloaded, the expedition waits for it to load.
            profile.lastSimTick = now;
            return;
        }
        // The uncached biome resolver uses the world's seed and biome source without loading a chunk.
        profile.biomeId = biomeIdAt(level, profile.x, profile.y, profile.z);
        simulateNeeds(level, data, profile, now);
        if (!profile.alive) return;
        NpcMobCombatSimulator.tick(level, data, profile, now);
        if (!profile.alive) return;
        if (simulateCommandedMovement(level, profile)) {
            profile.decisions++;
            profile.lastSimTick = now;
            return;
        }

        RandomSource random = RandomSource.create(level.getSeed() ^ profile.uuid.hashCode() ^ now);
        BlockPos current = new BlockPos(profile.x, profile.y, profile.z);
        boolean chunkLoaded = level.hasChunkAt(current);
        if (chunkLoaded) {
            profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, profile.x, profile.z);
            current = new BlockPos(profile.x, profile.y, profile.z);
        }

        NpcStrategicPlanner.refresh(profile, now);
        craftBasicTools(profile);
        NpcArmorCrafting.craftBestArmor(profile);
        NpcStrategicPlanner.refresh(profile, now);

        boolean needsFood = profile.hunger <= 65 && profile.totalFood() < 3;
        boolean atHomeDimension = NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                level.dimension().identifier().toString());
        boolean needsStarterHome = atHomeDimension && !profile.homeBuilt && !profile.virtualHomePending
                && now >= profile.nextHomeBuildAttempt
                && NpcHouseBuilder.nextAffordableTier(profile) == 1;
        boolean needsFurnishing = atHomeDimension && NpcHomeFurnishing.canProgress(profile);
        boolean needsHouseUpgrade = atHomeDimension && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0;
        boolean needsFacility = atHomeDimension && profile.homeBuilt && profile.homeFurnished
                && !profile.virtualHomePending && !NpcSettlementBuilder.nextFacilityId(profile).isBlank();
        boolean constructionInProgress = atHomeDimension
                && (NpcHouseBuilder.isConstructing(profile) || NpcSettlementBuilder.isConstructing(profile));
        BlockPos enchantingWork = NpcEnchantingProgression.workPosition(profile);
        boolean needsEnchanting = atHomeDimension && chunkLoaded
                && NpcEnchantingProgression.canEnchant(profile, level.registryAccess())
                && enchantingWork != null && level.hasChunkAt(enchantingWork);
        BlockPos equipmentWork = NpcEquipmentProgression.workPosition(profile);
        boolean needsEquipmentWork = atHomeDimension && chunkLoaded && equipmentWork != null
                && level.hasChunkAt(equipmentWork) && NpcEquipmentProgression.canProgress(level, profile);
        BlockPos furnaceWork = NpcHomeFurnishing.furnaceWorkPosition(profile);
        boolean needsSmelting = atHomeDimension && profile.homeFurnished && chunkLoaded
                && furnaceWork != null && level.hasChunkAt(furnaceWork)
                && NpcFurnaceProcessing.canProgress(level, profile);
        BlockPos craftingWork = NpcRecipeCrafting.workPosition(profile);
        boolean needsCrafting = atHomeDimension && profile.homeFurnished && chunkLoaded
                && craftingWork != null && level.hasChunkAt(craftingWork)
                && NpcRecipeCrafting.canProgress(level, profile);
        String selectedTask = NpcTaskPlanner.select(profile, now,
                new NpcTaskPlanner.Candidate("food", needsFood ? 125 : -1),
                new NpcTaskPlanner.Candidate("construction", constructionInProgress ? 105 : -1),
                new NpcTaskPlanner.Candidate("starter_home", needsStarterHome ? 94 : -1),
                new NpcTaskPlanner.Candidate("home_furnishing", needsFurnishing ? 82 : -1),
                new NpcTaskPlanner.Candidate("house_upgrade", needsHouseUpgrade ? 62 : -1),
                new NpcTaskPlanner.Candidate("smelting", needsSmelting ? 72 : -1),
                new NpcTaskPlanner.Candidate("strategic_progression",
                        chunkLoaded ? NpcStrategicPlanner.liveTaskPriority(level, profile)
                                : NpcStrategicPlanner.virtualTaskPriority(profile)),
                new NpcTaskPlanner.Candidate("crafting", needsCrafting ? 70 : -1),
                new NpcTaskPlanner.Candidate("equipment_work", needsEquipmentWork ? 58 : -1),
                new NpcTaskPlanner.Candidate("enchanting", needsEnchanting ? 52 : -1),
                new NpcTaskPlanner.Candidate("facility_build", needsFacility ? 48 : -1),
                new NpcTaskPlanner.Candidate("resource_gather", profile.hasInventorySpace() ? 34 : -1),
                new NpcTaskPlanner.Candidate("explore", 1));

        boolean foodAction = "food".equals(selectedTask) && needsFood && !chunkLoaded
                && simulateVirtualFoodWork(profile, random, now, data, true);

        if ("strategic_progression".equals(selectedTask) && !chunkLoaded) {
            boolean progressed = NpcStrategicPlanner.progressVirtual(data, profile, random, now);
            if (!progressed) NpcExplorationPlanner.advanceVirtual(level, data, profile, now);
            NpcTaskPlanner.renew(profile, now, 1_200L);
            profile.decisions++;
            profile.lastSimTick = now;
            return;
        }
        boolean starterHomeAction = false;
        boolean starterHomeFailed = false;
        if ("starter_home".equals(selectedTask) && needsStarterHome) {
            starterHomeAction = chunkLoaded
                    ? NpcHouseBuilder.buildNextLive(level, current, profile)
                    : planSmallShelter(profile);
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
                    : planSmallShelter(profile);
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
            BlockPos resource = chunkLoaded ? findProfessionResource(level, profile) : null;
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
                    simulateVirtualWork(profile, random, now, data);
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
    }


    /**
     * Simulates work in distant, unloaded regions without forcing chunk generation.
     * The same inventory is used by live AI and the auction house when the NPC returns.
     */
    private static boolean simulateVirtualFoodWork(NpcProfile profile, RandomSource random,
                                                       long now, SmartPlayersSavedData data,
                                                       boolean urgent) {
        if (profile.hunger > 65 || profile.totalFood() >= 3) return false;
        if (!urgent && random.nextInt(100) >= 65) return false;

        String food = NpcBiomeResources.forageFoodForBiome(profile.biomeId, random);
        boolean canStoreForage = !food.isBlank() && profile.canAddItem(food, 1);
        if (!food.isBlank() && (canStoreForage || profile.hunger <= 65)
                && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
            if (canStoreForage) profile.addItem(food, 1);
            else {
                NpcSurvivalNeeds.eatFoodItem(profile, food);
                profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
            }
            profile.lastAction = canStoreForage
                    ? "foraged " + food + " in " + profile.biomeId
                    : "foraged and immediately ate " + food + " in " + profile.biomeId;
            return true;
        }

        // Every profession can hunt when foraging fails; hunter is only a preference.
        food = NpcBiomeResources.meatForBiome(profile.biomeId, random);
        boolean canStoreMeat = profile.canAddItem(food, 1);
        if ((!canStoreMeat && profile.hunger > 65)
                || !NpcResourceLedger.harvest(data, profile, "food", 1, now)) return false;
        if (canStoreMeat) profile.addItem(food, 1);
        else {
            NpcSurvivalNeeds.eatFoodItem(profile, food);
            profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
        }
        profile.kills++;
        profile.coins = SmartPlayersSavedData.saturatingAdd(profile.coins, 2L, Long.MAX_VALUE / 2L);
        profile.lastAction = canStoreMeat
                ? "hunted " + food + " for food in " + profile.biomeId
                : "hunted and immediately ate " + food + " in " + profile.biomeId;
        if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
            NpcToolCrafting.damageTool(profile);
        }
        return true;
    }

    private static void simulateVirtualWork(NpcProfile profile, RandomSource random,
                                             long now, SmartPlayersSavedData data) {
        if (!profile.hasInventorySpace()) return;
        String biome = profile.biomeId == null ? "minecraft:plains" : profile.biomeId;

        if (NpcRecipeCrafting.needsSugarCane(profile)) {
            String cane = NpcBiomeResources.sugarCaneForBiome(biome);
            if (!cane.isBlank() && random.nextInt(100) < 40
                    && profile.canAddItem(cane, 3)
                    && NpcResourceLedger.harvest(data, profile, "farm", 1, now)) {
                profile.addItem(cane, 3);
                profile.lastAction = "gathered sugar cane for enchanting books while off-screen in " + biome;
                return;
            }
        }

        if (NpcRecipeCrafting.needsLeather(profile)
                && NpcBiomeResources.hasLeatherSourceForBiome(biome)
                && random.nextInt(100) < 25
                && profile.canAddItem("minecraft:leather", 1)
                && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
            profile.addItem("minecraft:leather", 1);
            profile.lastAction = "collected leather for enchanting books while off-screen in " + biome;
            return;
        }

        if ("farmer".equals(profile.profession)
                && profile.countItem("minecraft:wheat_seeds") == 0
                && profile.countItem("minecraft:carrot") == 0
                && profile.countItem("minecraft:potato") == 0
                && profile.countItem("minecraft:beetroot_seeds") == 0
                && random.nextInt(100) < 35
                && profile.canAddItem("minecraft:wheat_seeds", 1)
                && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
            profile.addItem("minecraft:wheat_seeds", 1);
            profile.lastAction = "foraged wheat seeds while off-screen";
            return;
        }

        if ("farmer".equals(profile.profession)
                && NpcSettlementBuilder.hasBuiltFacility(profile, "farmstead")
                && random.nextInt(100) < 45) {
            String crop = switch (random.nextInt(4)) {
                case 0 -> "minecraft:wheat";
                case 1 -> "minecraft:carrot";
                case 2 -> "minecraft:potato";
                default -> "minecraft:beetroot";
            };
            int cropAmount = 1 + random.nextInt(2);
            java.util.Map<String, Integer> output = new java.util.LinkedHashMap<>();
            output.put(crop, cropAmount);
            if ("minecraft:wheat".equals(crop)) output.put("minecraft:wheat_seeds", 1);
            if ("minecraft:beetroot".equals(crop)) output.put("minecraft:beetroot_seeds", 1);
            if (profile.canAddItems(output)
                    && NpcResourceLedger.harvest(data, profile, "farm", 1, now)) {
                output.forEach(profile::addItem);
                profile.lastAction = "harvested crops from the off-screen farmstead";
                return;
            }
        }

        if (NpcHomeFurnishing.needsWool(profile)) {
            String wool = NpcBiomeResources.sheepWoolForBiome(biome);
            if (!wool.isBlank() && NpcToolCrafting.ensureShears(profile)
                    && random.nextInt(100) < 40) {
                int amount = 1 + random.nextInt(3);
                if (profile.canAddItem(wool, amount)
                        && NpcResourceLedger.harvest(data, profile, "wool", amount, now)) {
                    profile.addItem(wool, amount);
                    profile.shearsDamage += amount;
                    if (profile.shearsDamage >= 238) {
                        profile.takeItem("minecraft:shears", 1);
                        profile.shearsDamage = 0;
                        profile.lastAction = "broke shears after gathering local sheep wool off-screen";
                    } else {
                        profile.lastAction = "gathered sheep wool in " + biome + " for a home bed";
                    }
                    return;
                }
            }
        }

        if (simulateVirtualFoodWork(profile, random, now, data, false)) return;

        if (random.nextInt(100) >= 42) return;

        if (NpcSettlementBuilder.needsConstructionStone(profile)
                && profile.equippedTool != null && profile.equippedTool.endsWith("_pickaxe")
                && random.nextInt(100) < 65) {
            int stone = 1 + random.nextInt(2);
            if (profile.canAddItem("minecraft:cobblestone", stone)
                    && NpcResourceLedger.harvest(data, profile, "stone", stone, now)) {
                profile.addItem("minecraft:cobblestone", stone);
                profile.lastAction = "quarried " + stone + " cobblestone for construction";
                NpcToolCrafting.damageTool(profile);
                return;
            }
        }

        if ("miner".equals(profile.profession)) {
            if (profile.equippedTool == null || !profile.equippedTool.endsWith("_pickaxe")) {
                String log = NpcBiomeResources.logForBiome(biome);
                if (!log.isBlank() && profile.canAddItem(log, 1)
                        && NpcResourceLedger.harvest(data, profile, "wood", 1, now)) {
                    profile.addItem(log, 1);
                    profile.coins = SmartPlayersSavedData.saturatingAdd(
                            profile.coins, NpcLootTable.coinReward(log), Long.MAX_VALUE / 2L);
                    profile.lastAction = "gathered " + log + " while off-screen";
                    NpcToolCrafting.damageTool(profile);
                } else {
                    String block = NpcBiomeResources.fallbackResourceForBiome(biome, random);
                    if (block.isBlank()) {
                        profile.lastAction = "scouting for wood in " + biome;
                    } else if (profile.canAddItem(block, 1)
                            && NpcResourceLedger.harvest(data, profile, "stone", 1, now)) {
                        profile.addItem(block, 1);
                        profile.lastAction = "collected " + block + " while off-screen";
                    } else {
                        profile.lastAction = "regional resources depleted or inventory is full in " + biome;
                    }
                }
            } else {
                String ore = NpcBiomeResources.oreForBiome(biome, profile.y, random);
                if (profile.canAddItem(ore, 1)
                        && NpcResourceLedger.harvest(data, profile, "ore", 1, now)) {
                    profile.addItem(ore, 1);
                    profile.coins = SmartPlayersSavedData.saturatingAdd(
                            profile.coins, oreReward(ore), Long.MAX_VALUE / 2L);
                    NpcExperienceProgression.grantForOreDrop(profile, ore, random);
                    profile.lastAction = "mined " + ore + " in " + biome;
                    NpcToolCrafting.damageTool(profile);
                } else {
                    profile.lastAction = "scouting for ore in " + biome;
                }
            }
            return;
        }

        if ("hunter".equals(profile.profession)) {
            String meat = NpcBiomeResources.meatForBiome(biome, random);
            if (profile.canAddItem(meat, 1)
                    && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
                profile.addItem(meat, 1);
                profile.coins = SmartPlayersSavedData.saturatingAdd(profile.coins, 2L, Long.MAX_VALUE / 2L);
                profile.lastAction = "hunted " + meat + " in " + biome;
                if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
                    NpcToolCrafting.damageTool(profile);
                }
            } else {
                profile.lastAction = "local hunting grounds are depleted or inventory is full in " + biome;
            }
            return;
        }

        if ("farmer".equals(profile.profession) && profile.hunger <= 80) {
            String food = NpcBiomeResources.forageFoodForBiome(biome, random);
            if (!food.isBlank() && profile.canAddItem(food, 1)
                    && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
                profile.addItem(food, 1);
                profile.lastAction = "gathered food " + food + " in " + biome;
                return;
            }
        }

        String log = NpcBiomeResources.logForBiome(biome);
        if (!log.isBlank()) {
            int amount = 1 + (random.nextInt(100) < 18 ? 1 : 0);
            if (profile.canAddItem(log, amount)
                    && NpcResourceLedger.harvest(data, profile, "wood", amount, now)) {
                profile.addItem(log, amount);
                profile.coins = SmartPlayersSavedData.saturatingAdd(
                        profile.coins, (long) amount * NpcLootTable.coinReward(log), Long.MAX_VALUE / 2L);
                profile.lastAction = "gathered " + log + " in " + biome;
                NpcToolCrafting.damageTool(profile);
                return;
            }
        }

        String block = NpcBiomeResources.fallbackResourceForBiome(biome, random);
        if (block.isBlank()) {
            profile.lastAction = "scouting for resources in " + biome;
            return;
        }
        if (profile.canAddItem(block, 1)
                && NpcResourceLedger.harvest(data, profile, "stone", 1, now)) {
            profile.addItem(block, 1);
            profile.lastAction = "collected " + block + " in " + biome;
        } else {
            profile.lastAction = "regional resources depleted or inventory is full in " + biome;
        }
    }

    private static void craftBasicTools(NpcProfile profile) {
        NpcToolCrafting.craftBestTool(profile);
    }

    private static BlockPos findProfessionResource(ServerLevel level, NpcProfile profile) {
        if (NpcStrategicPlanner.hasIronArmorGoal(profile)) {
            if (NpcStrategicPlanner.needsWoodForPickaxe(profile)
                    || !NpcToolCrafting.hasPickaxeAtTier(profile, 1)) {
                return findNearbyLog(level, profile, 7);
            }
            if (NpcStrategicPlanner.needsCobblestone(profile)) {
                return findNearbyStone(level, profile);
            }
            if (NpcStrategicPlanner.needsIronOre(level, profile)) {
                return NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                        ? findNearbyOreByPath(level, profile, "iron_ore")
                        : findNearbyLog(level, profile, 7);
            }
            if (NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)) {
                return NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                        ? findNearbyOreByPath(level, profile, "coal_ore")
                        : findNearbyLog(level, profile, 7);
            }
        }
        NpcNetherExpedition.preparePortalMaterials(level, null, profile);
        BlockPos portalMaterial = NpcNetherExpedition.findPortalMaterialTarget(
                level, new BlockPos(profile.x, profile.y, profile.z), profile, 8);
        if (portalMaterial != null) return portalMaterial;
        if (profile.equippedTool != null && profile.equippedTool.endsWith("_pickaxe")) {
            if ("miner".equals(profile.profession)) {
                BlockPos ore = findNearbyOre(level, profile);
                if (ore != null) return ore;
            }
            if (NpcSettlementBuilder.needsConstructionStone(profile)) {
                BlockPos stone = findNearbyStone(level, profile);
                if (stone != null) return stone;
            }
        }
        if ("farmer".equals(profile.profession) && profile.hunger <= 70) {
            BlockPos food = findNearbyBerry(level, profile);
            if (food != null) return food;
        }
        // Every play style can gather wood for tools, food and shelter when no preferred resource is nearby.
        return findNearbyLog(level, profile, 7);
    }

    private static BlockPos findNearbyBerry(ServerLevel level, NpcProfile profile) {
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    BlockState state = level.getBlockState(candidate);
                    if (state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2) return candidate;
                }
            }
        }
        return null;
    }

    private static BlockPos findNearbyOreByPath(ServerLevel level, NpcProfile profile, String wantedOre) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                int minY = Math.max(level.getMinY() + 1, profile.y - 96);
                int maxY = Math.min(level.getMaxY() - 1, profile.y + 3);
                for (int y = minY; y <= maxY; y++) {
                    BlockPos candidate = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(candidate)) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(
                            level.getBlockState(candidate).getBlock()).getPath();
                    if (!path.contains(wantedOre)) continue;
                    double distance = candidate.distToCenterSqr(
                            profile.x + 0.5D, profile.y, profile.z + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearbyOre(ServerLevel level, NpcProfile profile) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                int minDy = NpcDimensionPolicy.isNether(profile.dimensionId) ? -48 : -8;
                int maxDy = NpcDimensionPolicy.isNether(profile.dimensionId) ? 8 : 3;
                for (int dy = minDy; dy <= maxDy; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                            || !level.hasChunkAt(candidate)) continue;
                    String path = BuiltInRegistries.BLOCK.getKey(level.getBlockState(candidate).getBlock()).getPath();
                    boolean ancientDebris = "ancient_debris".equals(path);
                    if (!path.endsWith("_ore") && !ancientDebris) continue;
                    if (ancientDebris && NpcToolCrafting.tierOf(profile.equippedTool) < 4) continue;
                    double distance = candidate.distToCenterSqr(profile.x + 0.5D,
                            profile.y, profile.z + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos findNearbyStone(ServerLevel level, NpcProfile profile) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)
                        || !level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -8; dy <= 0; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.STONE)) continue;
                    double distance = candidate.distToCenterSqr(profile.x + 0.5D,
                            profile.y, profile.z + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static int oreReward(String itemId) {
        if (itemId.contains("diamond")) return 20;
        if (itemId.contains("emerald")) return 18;
        if (itemId.contains("gold")) return 8;
        if (itemId.contains("iron")) return 5;
        if (itemId.contains("coal") || itemId.contains("copper")) return 2;
        return 1;
    }


    private static boolean simulateCommandedMovement(ServerLevel level, NpcProfile profile) {
        String mode = profile.commandMode == null ? "autonomous" : profile.commandMode;
        if ("autonomous".equals(mode) || "stay".equals(mode)) return "stay".equals(mode);

        if ("follow".equals(mode)) {
            try {
                if (profile.commandPlayerId == null || profile.commandPlayerId.isBlank()) {
                    profile.commandMode = "autonomous";
                    return false;
                }
                UUID playerId = UUID.fromString(profile.commandPlayerId);
                var player = level.getServer().getPlayerList().getPlayer(playerId);
                if (player != null && player.level() == level) {
                    profile.commandX = player.blockPosition().getX();
                    profile.commandY = player.blockPosition().getY();
                    profile.commandZ = player.blockPosition().getZ();
                } else if (player != null) {
                    profile.lastAction = "waiting for followed player in another dimension";
                    return true;
                }
            } catch (IllegalArgumentException | NullPointerException exception) {
                profile.commandMode = "autonomous";
                return false;
            }
        }

        if ("follow".equals(mode) || "guard".equals(mode)) {
            int dx = profile.commandX - profile.x;
            int dz = profile.commandZ - profile.z;
            long distanceSquared = (long) dx * dx + (long) dz * dz;
            int radius = "guard".equals(mode) ? profile.commandRadius : 4;
            if (distanceSquared > (long) radius * radius) {
                profile.x = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.x, profile.commandX, 2));
                profile.z = NpcDimensionPolicy.clampCoordinate(profile.dimensionId,
                        moveTowards(profile.z, profile.commandZ, 2));
                if (level.hasChunkAt(new BlockPos(profile.x, profile.y, profile.z))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, profile.x, profile.z);
                }
            }
            profile.lastAction = "follow".equals(mode) ? "following player" : "guarding location";
            return true;
        }

        profile.commandMode = "autonomous";
        return false;
    }

    private static int moveTowards(int current, int target, int step) {
        int delta = target - current;
        if (Math.abs(delta) <= step) return target;
        return current + Integer.signum(delta) * step;
    }

    private static void simulateNeeds(ServerLevel level, SmartPlayersSavedData data,
                                      NpcProfile profile, long now) {
        NpcSurvivalNeeds.advanceHunger(profile, now);
        if (profile.hunger <= 65 && profile.totalFood() == 0) {
            gatherOfflineFood(level, profile, data, now);
        }

        String eaten = NpcSurvivalNeeds.consumeFood(profile);
        if (!eaten.isBlank()) {
            profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.lastAction = "ate " + eaten;
            data.changed();
        }

        int starvationDamage = NpcSurvivalNeeds.advanceStarvation(profile, now);
        if (starvationDamage > 0) {
            profile.health = Math.max(0, profile.health - starvationDamage);
            if (profile.health == 0) {
                data.markNpcDead(profile.uuid, "starvation", now);
                profile.lastAction = "died from starvation";
                data.changed();
            }
        }
    }

    private static boolean collectFoodOrEat(ServerLevel level, BlockPos position,
                                             NpcProfile profile, String itemId, int amount) {
        if (amount <= 0) return false;
        int remaining = amount;
        boolean ate = false;
        if (!profile.canAddItem(itemId, 1) && profile.hunger <= 65
                && NpcSurvivalNeeds.eatFoodItem(profile, itemId)) {
            profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.lastAction = "ate " + itemId + " from a nearby harvest";
            remaining--;
            ate = true;
        }
        if (remaining > 0) NpcLootCollection.collectOrDrop(level, position, profile, itemId, remaining);
        return ate;
    }

    private static void gatherOfflineFood(ServerLevel level, NpcProfile profile,
                                             SmartPlayersSavedData data, long now) {
        BlockPos origin = new BlockPos(profile.x, profile.y, profile.z);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    BlockState state = level.getBlockState(candidate);
                    if (state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2) {
                        int amount = state.getValue(SweetBerryBushBlock.AGE) == 3 ? 2 : 1;
                        level.setBlock(candidate, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
                        NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, now);
                        boolean ate = collectFoodOrEat(level, candidate, profile,
                                "minecraft:sweet_berries", amount);
                        if (!ate) profile.lastAction = "foraged sweet berries";
                        return;
                    }

                    if (!(state.getBlock() instanceof CropBlock crop)
                            || state.getValue(CropBlock.AGE) < crop.getMaxAge()) continue;
                    String cropId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                    boolean ateDuringHarvest;
                    switch (cropId) {
                        case "carrots" -> ateDuringHarvest = collectFoodOrEat(
                                level, candidate, profile, "minecraft:carrot", 2);
                        case "potatoes" -> ateDuringHarvest = collectFoodOrEat(
                                level, candidate, profile, "minecraft:potato", 2);
                        case "beetroots" -> {
                            ateDuringHarvest = collectFoodOrEat(
                                    level, candidate, profile, "minecraft:beetroot", 1);
                            NpcLootCollection.collectOrDrop(
                                    level, candidate, profile, "minecraft:beetroot_seeds", 1);
                        }
                        case "wheat" -> {
                            ateDuringHarvest = false;
                            NpcLootCollection.collectOrDrop(level, candidate, profile, "minecraft:wheat", 1);
                            NpcLootCollection.collectOrDrop(level, candidate, profile, "minecraft:wheat_seeds", 1);
                        }
                        default -> {
                            continue;
                        }
                    }
                    level.setBlock(candidate, Blocks.AIR.defaultBlockState(), 3);
                    NpcResourceLedger.recordPhysicalHarvest(data, profile, "farm", 1, now);
                    NpcFarming.plantAt(level, candidate, profile);
                    if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
                    else if (!ateDuringHarvest) profile.lastAction = "harvested " + cropId;
                    return;
                }
            }
        }
    }

    private static BlockPos findNearbyLog(ServerLevel level, NpcProfile profile, int radius) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(profile.dimensionId, x, z)) continue;
                if (!level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                int groundY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                for (int dy = 0; dy <= 7; dy++) {
                    BlockPos candidate = new BlockPos(x, groundY + dy, z);
                    if (!level.hasChunkAt(candidate)) continue;
                    if (level.getBlockState(candidate).is(BlockTags.LOGS)) {
                        double distance = candidate.distToCenterSqr(
                                profile.x + 0.5D, profile.y, profile.z + 0.5D);
                        if (distance < bestDistance) {
                            best = candidate;
                            bestDistance = distance;
                        }
                    }
                }
            }
        }
        return best;
    }

    static boolean planSmallShelter(NpcProfile profile) {
        return NpcHouseBuilder.planNextVirtual(profile);
    }

    static int clamp(int coord) {
        return Math.max(MIN_TRAVEL_COORD, Math.min(MAX_TRAVEL_COORD, coord));
    }
}
