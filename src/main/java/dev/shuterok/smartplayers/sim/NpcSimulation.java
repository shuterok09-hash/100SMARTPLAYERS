package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.ai.NpcSurvivalGoalPolicy;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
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
                profile.pendingDeathInventory.remove(entry.getKey());
                continue;
            }
            if (item == net.minecraft.world.item.Items.AIR) {
                profile.pendingDeathInventory.remove(entry.getKey());
                continue;
            }
            int remaining = Math.max(0, entry.getValue());
            int stackLimit = Math.max(1, new net.minecraft.world.item.ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                net.minecraft.world.entity.item.ItemEntity drop =
                        new net.minecraft.world.entity.item.ItemEntity(level, dropX, dropY + 0.25D,
                                dropZ, new net.minecraft.world.item.ItemStack(item, count));
                if (!level.addFreshEntity(drop)) {
                    // A blocked border or entity-cap rejection must not silently destroy old-life loot.
                    profile.pendingDeathInventory.put(entry.getKey(), remaining);
                    return;
                }
                remaining -= count;
            }
            profile.pendingDeathInventory.remove(entry.getKey());
        }

        if (profile.pendingDeathTool != null && !profile.pendingDeathTool.isBlank()) {
            try {
                net.minecraft.world.item.ItemStack toolStack = profile.pendingDeathToolData != null
                        && !profile.pendingDeathToolData.isBlank()
                        ? new dev.shuterok.smartplayers.data.NpcStoredStack(profile.pendingDeathTool, 1,
                                profile.pendingDeathToolData).toItemStack(level.registryAccess())
                        : net.minecraft.world.item.ItemStack.EMPTY;
                if (toolStack.isEmpty()) {
                    Item item = BuiltInRegistries.ITEM.getValue(
                            net.minecraft.resources.Identifier.parse(profile.pendingDeathTool));
                    if (item != net.minecraft.world.item.Items.AIR) {
                        toolStack = new net.minecraft.world.item.ItemStack(item);
                        if (toolStack.getMaxDamage() > 0) {
                            toolStack.setDamageValue(Math.min(toolStack.getMaxDamage() - 1,
                                    Math.max(0, profile.pendingDeathToolDamage)));
                        }
                    }
                }
                if (!toolStack.isEmpty()) {
                    net.minecraft.world.entity.item.ItemEntity drop =
                            new net.minecraft.world.entity.item.ItemEntity(level, dropX, dropY + 0.25D,
                                    dropZ, toolStack);
                    if (!level.addFreshEntity(drop)) return;
                }
            } catch (RuntimeException ignored) {
                // Invalid legacy equipment is discarded rather than keeping the death queue stuck forever.
            }
            profile.pendingDeathTool = "";
            profile.pendingDeathToolData = "";
            profile.pendingDeathToolDamage = 0;
        }
        if (profile.pendingDeathInventoryStacks != null) {
            for (var stored : new ArrayList<>(profile.pendingDeathInventoryStacks)) {
                var stack = stored == null ? net.minecraft.world.item.ItemStack.EMPTY
                        : stored.toItemStack(level.registryAccess());
                if (stack.isEmpty()) {
                    profile.pendingDeathInventoryStacks.remove(stored);
                    continue;
                }
                net.minecraft.world.entity.item.ItemEntity drop =
                        new net.minecraft.world.entity.item.ItemEntity(level, dropX, dropY + 0.25D,
                                dropZ, stack);
                if (!level.addFreshEntity(drop)) return;
                profile.pendingDeathInventoryStacks.remove(stored);
            }
        }
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "helmet")) return;
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "chestplate")) return;
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "leggings")) return;
        if (!dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "boots")) return;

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
            ItemStack stack = new NpcStoredStack(itemId, 1, payload, damage).toItemStack(level.registryAccess());
            if (!stack.isEmpty() && !level.addFreshEntity(
                    new net.minecraft.world.entity.item.ItemEntity(level, x, y, z, stack))) return false;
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

        if (NpcVirtualActionExecutor.execute(
                level, data, profile, random, now, current, chunkLoaded)) return;
    }

    /**
     * Simulates work in distant, unloaded regions without forcing chunk generation.
     * The same inventory is used by live AI and the auction house when the NPC returns.
     */

    private static void craftBasicTools(NpcProfile profile) {
        NpcToolCrafting.craftBestTool(profile);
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
        if (NpcSurvivalGoalPolicy.needsFood(profile)) {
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
        if (!profile.canAddItem(itemId, 1) && NpcSurvivalGoalPolicy.needsFood(profile)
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

    static boolean planSmallShelter(NpcProfile profile) {
        return NpcHouseBuilder.planNextVirtual(profile);
    }

    static int clamp(int coord) {
        return Math.max(MIN_TRAVEL_COORD, Math.min(MAX_TRAVEL_COORD, coord));
    }
}
