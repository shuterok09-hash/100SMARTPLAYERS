package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.market.NpcMarketplace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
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
    public static final int WORLD_SIZE = 1000;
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
        // Keep the entire survival session inside the same seed-generated 1000 x 1000 play area.
        for (ServerLevel dimension : server.getAllLevels()) {
            dimension.getWorldBorder().setCenter(0.0D, 0.0D);
            dimension.getWorldBorder().setSize(WORLD_SIZE);
        }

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
            int x = random.nextInt(WORLD_SIZE - 1) - (WORLD_SIZE / 2 - 1);
            int z = random.nextInt(WORLD_SIZE - 1) - (WORLD_SIZE / 2 - 1);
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
        ServerLevel level = server.overworld();
        NpcClanEngine.tick(server, tick);
        NpcClanEngine.buildRelationships(data, tick);
        NpcGroupEngine.tick(data, tick);

        if (tick % 20L == 0L) materializeNearby(level, data);
        if (tick % 1200L == 0L) NpcMarketplace.tick(level, data);
        NpcCombatSimulator.tick(level, data, tick);

        if (data.profiles.isEmpty() || tick % 5L != 0L) return;

        List<NpcProfile> profiles = new ArrayList<>(data.profiles.values());
        int count = Math.min(5, profiles.size());
        for (int i = 0; i < count; i++) {
            int index = Math.floorMod(data.offlineCursor++, profiles.size());
            NpcProfile profile = profiles.get(index);
            if (profile.alive) advance(level, data, profile);
        }
        data.changed();
    }

    private static void materializeNearby(ServerLevel level, SmartPlayersSavedData data) {
        for (NpcProfile profile : data.profiles.values()) {
            if (profile.pendingDeathDrops) {
                materializePendingDeathLoot(level, data, profile);
                continue;
            }
            if (!profile.alive) continue;

            if (profile.virtualHomePending) {
                BlockPos homeProbe = new BlockPos(profile.homeX, profile.homeY, profile.homeZ);
                if (level.hasChunkAt(homeProbe) && materializeVirtualShelter(level, profile)) {
                    data.changed();
                }
            }

            BlockPos probe = new BlockPos(profile.x, profile.y, profile.z);
            if (!level.hasChunkAt(probe)) continue;

            profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, profile.x, profile.z);
            BlockPos pos = new BlockPos(profile.x, profile.y, profile.z);
            if (level.getEntity(UUID.fromString(profile.uuid)) != null) continue;

            boolean nearPlayer = level.players().stream().anyMatch(player ->
                    player.blockPosition().distSqr(pos) <= 64.0D * 64.0D);
            if (!nearPlayer) continue;

            SmartPlayerEntity entity = ModEntities.SMART_PLAYER.get().create(level, EntitySpawnReason.EVENT);
            if (entity == null) continue;
            entity.setUUID(UUID.fromString(profile.uuid));
            entity.initializeProfile(profile.name, profile.groupId);
            entity.snapTo(profile.x + 0.5D, profile.y, profile.z + 0.5D, 0.0F, 0.0F);
            entity.setHealth(Math.max(1.0F, Math.min(20.0F, profile.health)));
            LiveNpcBrain.restoreEquipment(entity, profile);
            level.addFreshEntity(entity);
        }
    }

    private static void materializePendingDeathLoot(ServerLevel level, SmartPlayersSavedData data,
                                                      NpcProfile profile) {
        BlockPos savedPosition = new BlockPos(profile.x, profile.y, profile.z);
        // Only use a chunk that is already loaded for ordinary gameplay. Never request one here.
        if (!level.hasChunkAt(savedPosition)) return;

        int dropY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, profile.x, profile.z);
        double dropX = profile.x + 0.5D;
        double dropZ = profile.z + 0.5D;
        for (var entry : new ArrayList<>(profile.inventory.entrySet())) {
            Item item;
            try {
                item = BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse(entry.getKey()));
            } catch (RuntimeException exception) {
                profile.inventory.remove(entry.getKey());
                continue;
            }
            if (item == net.minecraft.world.item.Items.AIR) {
                profile.inventory.remove(entry.getKey());
                continue;
            }
            int remaining = Math.max(0, entry.getValue());
            int stackLimit = Math.max(1, new net.minecraft.world.item.ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(
                        level, dropX, dropY + 0.25D, dropZ,
                        new net.minecraft.world.item.ItemStack(item, count)));
                remaining -= count;
            }
            profile.inventory.remove(entry.getKey());
        }

        if (profile.equippedTool != null && !profile.equippedTool.isBlank()) {
            try {
                Item item = BuiltInRegistries.ITEM.getValue(
                        net.minecraft.resources.Identifier.parse(profile.equippedTool));
                if (item != net.minecraft.world.item.Items.AIR) {
                    net.minecraft.world.item.ItemStack toolStack = new net.minecraft.world.item.ItemStack(item);
                    if (toolStack.getMaxDamage() > 0) {
                        toolStack.setDamageValue(Math.min(toolStack.getMaxDamage() - 1,
                                Math.max(0, profile.equippedToolDamage)));
                    }
                    level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(
                            level, dropX, dropY + 0.25D, dropZ, toolStack));
                }
            } catch (RuntimeException ignored) {
                // Invalid legacy equipment is discarded rather than keeping the death queue stuck forever.
            }
            profile.equippedTool = "";
            profile.equippedToolDamage = 0;
        }
        dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "helmet");
        dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "chestplate");
        dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "leggings");
        dropPendingArmor(level, dropX, dropY + 0.25D, dropZ, profile, "boots");

        profile.pendingDeathDrops = false;
        profile.y = dropY;
        profile.lastAction = "dropped inventory at death location";
        data.changed();
    }

    private static void dropPendingArmor(ServerLevel level, double x, double y, double z,
                                          NpcProfile profile, String slot) {
        String itemId = NpcArmorCrafting.item(profile, slot);
        if (itemId.isBlank()) return;
        try {
            net.minecraft.world.item.Item item = BuiltInRegistries.ITEM.getValue(
                    net.minecraft.resources.Identifier.parse(itemId));
            if (item != net.minecraft.world.item.Items.AIR) {
                net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(item);
                if (stack.getMaxDamage() > 0) {
                    stack.setDamageValue(Math.min(stack.getMaxDamage() - 1,
                            Math.max(0, NpcArmorCrafting.damage(profile, slot))));
                }
                level.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(level, x, y, z, stack));
            }
        } catch (RuntimeException ignored) {
        }
        NpcArmorCrafting.setItem(profile, slot, "");
        NpcArmorCrafting.setDamage(profile, slot, 0);
    }

    private static void advance(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        SmartPlayerEntity live = null;
        try {
            var found = level.getEntity(UUID.fromString(profile.uuid));
            if (found instanceof SmartPlayerEntity smartPlayer) live = smartPlayer;
        } catch (IllegalArgumentException ignored) {
            data.markNpcDead(profile.uuid, "invalid UUID");
            return;
        }

        if (live != null) {
            profile.x = live.blockPosition().getX();
            profile.y = live.blockPosition().getY();
            profile.z = live.blockPosition().getZ();
            profile.health = Math.max(0, Math.min(20, Math.round(live.getHealth())));

            SmartPlayerEntity activeNpc = live;
            boolean nearActivePlayer = level.players().stream().anyMatch(player ->
                    player.distanceToSqr(activeNpc) <= 64.0D * 64.0D);
            if (nearActivePlayer) {
                profile.lastSimTick = level.getGameTime();
                return;
            }

            // A loaded entity outside the active-player radius would otherwise stop ticking
            // while also blocking virtual simulation. Save its state and return it to the profile.
            live.discard();
        }

        long now = level.getGameTime();
        // The uncached biome resolver uses the world's seed and biome source without loading a chunk.
        profile.biomeId = biomeIdAt(level, profile.x, profile.y, profile.z);
        simulateNeeds(level, data, profile, now);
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

        craftBasicTools(profile);
        NpcArmorCrafting.craftBestArmor(profile);
        if (chunkLoaded) {
            NpcFarming.plantNearby(level, current, profile);
            NpcFarming.createFarmPlot(level, profile);
        }
        boolean shelterAction = false;
        if (!profile.homeBuilt && profile.totalLogs() >= 9) {
            shelterAction = chunkLoaded
                    ? buildSmallShelter(level, profile)
                    : planSmallShelter(profile);
        }
        if (shelterAction) {
            profile.lastAction = chunkLoaded ? "built a shelter" : "planned a shelter while off-screen";
        } else {
            BlockPos resource = chunkLoaded ? findProfessionResource(level, profile) : null;
            if (resource != null) {
                BlockState state = level.getBlockState(resource);
                if ("farmer".equals(profile.profession) && state.is(Blocks.SWEET_BERRY_BUSH)) {
                    int berries = state.getValue(SweetBerryBushBlock.AGE) == 3 ? 2 : 1;
                    level.setBlock(resource, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
                    profile.addItem("minecraft:sweet_berries", berries);
                    profile.lastAction = "foraged sweet berries";
                } else {
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    if (level.destroyBlock(resource, false)) {
                        RandomSource dropRandom = RandomSource.create(
                                level.getSeed() ^ level.getGameTime() ^ resource.asLong());
                        NpcLootTable.dropsForBlock(blockId, dropRandom)
                                .forEach(profile::addItem);
                        profile.coins = SmartPlayersSavedData.saturatingAdd(
                                profile.coins, NpcLootTable.coinReward(blockId), Long.MAX_VALUE / 2L);
                        profile.lastAction = ("miner".equals(profile.profession) ? "mined " : "gathered ") + blockId;
                    }
                }
            } else {
                // A loaded chunk is authoritative: if no real resource was found there,
                // the NPC must not invent drops. Abstract work is only used while its chunk is unloaded.
                if (!chunkLoaded) {
                    simulateVirtualWork(profile, random);
                }
                int nextX = clamp(profile.x + random.nextInt(7) - 3);
                int nextZ = clamp(profile.z + random.nextInt(7) - 3);
                profile.x = nextX;
                profile.z = nextZ;
                // Do not call heightmap queries for unloaded chunks; they can cause world generation.
                if (level.hasChunkAt(new BlockPos(nextX, profile.y, nextZ))) {
                    profile.y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, nextX, nextZ);
                }
                if (!"stay".equals(profile.commandMode)) profile.lastAction = "exploring";
            }
        }

        profile.decisions++;
        profile.lastSimTick = now;
    }


    /**
     * Simulates work in distant, unloaded regions without forcing chunk generation.
     * The same inventory is used by live AI and the auction house when the NPC returns.
     */
    private static void simulateVirtualWork(NpcProfile profile, RandomSource random) {
        String biome = profile.biomeId == null ? "minecraft:plains" : profile.biomeId;

        if (profile.hunger <= 65 && profile.totalFood() < 3 && random.nextInt(100) < 65) {
            String food = NpcBiomeResources.forageFoodForBiome(biome, random);
            if (!food.isBlank()) {
                profile.addItem(food, 1);
                profile.lastAction = "foraged " + food + " in " + biome;
                return;
            }

            // Any survival player can hunt when foraging fails; hunter is only a preference, not a job lock.
            food = NpcBiomeResources.meatForBiome(biome, random);
            profile.addItem(food, 1);
            profile.kills++;
            profile.coins = SmartPlayersSavedData.saturatingAdd(profile.coins, 2L, Long.MAX_VALUE / 2L);
            profile.lastAction = "hunted " + food + " for food in " + biome;
            if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
                NpcToolCrafting.damageTool(profile);
            }
            return;
        }

        if (random.nextInt(100) >= 42) return;

        if ("miner".equals(profile.profession)) {
            if (profile.equippedTool == null || !profile.equippedTool.endsWith("_pickaxe")) {
                String log = NpcBiomeResources.logForBiome(biome);
                if (!log.isBlank()) {
                    profile.addItem(log, 1);
                    profile.coins = SmartPlayersSavedData.saturatingAdd(
                            profile.coins, NpcLootTable.coinReward(log), Long.MAX_VALUE / 2L);
                    profile.lastAction = "gathered " + log + " while off-screen";
                    NpcToolCrafting.damageTool(profile);
                } else {
                    String block = NpcBiomeResources.fallbackResourceForBiome(biome, random);
                    if (block.isBlank()) {
                        profile.lastAction = "scouting for wood in " + biome;
                    } else {
                        profile.addItem(block, 1);
                        profile.lastAction = "collected " + block + " while off-screen";
                    }
                }
            } else {
                String ore = NpcBiomeResources.oreForBiome(biome, profile.y, random);
                profile.addItem(ore, 1);
                profile.coins = SmartPlayersSavedData.saturatingAdd(
                        profile.coins, oreReward(ore), Long.MAX_VALUE / 2L);
                profile.lastAction = "mined " + ore + " in " + biome;
                NpcToolCrafting.damageTool(profile);
            }
            return;
        }

        if ("hunter".equals(profile.profession)) {
            String meat = NpcBiomeResources.meatForBiome(biome, random);
            profile.addItem(meat, 1);
            profile.coins = SmartPlayersSavedData.saturatingAdd(profile.coins, 2L, Long.MAX_VALUE / 2L);
            profile.lastAction = "hunted " + meat + " in " + biome;
            if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
                NpcToolCrafting.damageTool(profile);
            }
            return;
        }

        if ("farmer".equals(profile.profession) && profile.hunger <= 80) {
            String food = NpcBiomeResources.forageFoodForBiome(biome, random);
            if (!food.isBlank()) {
                profile.addItem(food, 1);
                profile.lastAction = "gathered food " + food + " in " + biome;
                return;
            }
        }

        String log = NpcBiomeResources.logForBiome(biome);
        if (!log.isBlank()) {
            int amount = 1 + (random.nextInt(100) < 18 ? 1 : 0);
            profile.addItem(log, amount);
            profile.coins = SmartPlayersSavedData.saturatingAdd(
                    profile.coins, (long) amount * NpcLootTable.coinReward(log), Long.MAX_VALUE / 2L);
            profile.lastAction = "gathered " + log + " in " + biome;
            NpcToolCrafting.damageTool(profile);
            return;
        }

        String block = NpcBiomeResources.fallbackResourceForBiome(biome, random);
        if (block.isBlank()) {
            profile.lastAction = "scouting for resources in " + biome;
            return;
        }
        profile.addItem(block, 1);
        profile.lastAction = "collected " + block + " in " + biome;
    }

    private static void craftBasicTools(NpcProfile profile) {
        NpcToolCrafting.craftBestTool(profile);
    }

    private static BlockPos findProfessionResource(ServerLevel level, NpcProfile profile) {
        if ("miner".equals(profile.profession) && profile.equippedTool != null
                && profile.equippedTool.endsWith("_pickaxe")) {
            BlockPos ore = findNearbyOre(level, profile);
            if (ore != null) return ore;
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
                if (!level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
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

    private static BlockPos findNearbyOre(ServerLevel level, NpcProfile profile) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -8; dy <= 3; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    String path = BuiltInRegistries.BLOCK.getKey(level.getBlockState(candidate).getBlock()).getPath();
                    if (!path.endsWith("_ore")) continue;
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
                profile.x = moveTowards(profile.x, profile.commandX, 2);
                profile.z = moveTowards(profile.z, profile.commandZ, 2);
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
        if (profile.lastFoodTick <= 0L) profile.lastFoodTick = now;
        long intervals = Math.min(8L, Math.max(0L, (now - profile.lastFoodTick) / 1200L));
        if (intervals > 0L) {
            profile.hunger = Math.max(0, profile.hunger - (int) intervals);
            profile.lastFoodTick += intervals * 1200L;
        }

        if (profile.hunger <= 65 && profile.totalFood() == 0) {
            gatherOfflineFood(level, profile);
        }
        if (profile.hunger <= 65) {
            for (String itemId : new ArrayList<>(profile.inventory.keySet())) {
                if (!NpcProfile.isFood(itemId) || !profile.takeItem(itemId, 1)) continue;
                profile.hunger = Math.min(100, profile.hunger + foodValue(itemId));
                profile.health = Math.min(20, profile.health + 2);
                profile.lastAction = "ate " + itemId;
                data.changed();
                break;
            }
        }

        int starvationDamage = profile.advanceStarvation(now, 200L, 20);
        if (starvationDamage > 0) {
            profile.health = Math.max(0, profile.health - starvationDamage);
            if (profile.health == 0) {
                data.markNpcDead(profile.uuid, "starvation");
                profile.lastAction = "died from starvation";
                data.changed();
            }
        }
    }

    private static int foodValue(String itemId) {
        if (itemId.endsWith(":cooked_beef") || itemId.endsWith(":cooked_porkchop")) return 35;
        if (itemId.endsWith(":bread") || itemId.endsWith(":baked_potato")) return 25;
        if (itemId.endsWith(":cooked_mutton") || itemId.endsWith(":cooked_chicken")
                || itemId.endsWith(":cooked_salmon")) return 20;
        return 12;
    }

    private static void gatherOfflineFood(ServerLevel level, NpcProfile profile) {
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
                        profile.addItem("minecraft:sweet_berries", amount);
                        profile.lastAction = "foraged sweet berries";
                        return;
                    }

                    if (!(state.getBlock() instanceof CropBlock crop)
                            || state.getValue(CropBlock.AGE) < crop.getMaxAge()) continue;
                    String cropId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                    switch (cropId) {
                        case "carrots" -> profile.addItem("minecraft:carrot", 2);
                        case "potatoes" -> profile.addItem("minecraft:potato", 2);
                        case "beetroots" -> {
                            profile.addItem("minecraft:beetroot", 1);
                            profile.addItem("minecraft:beetroot_seeds", 1);
                        }
                        case "wheat" -> {
                            profile.addItem("minecraft:wheat", 1);
                            profile.addItem("minecraft:wheat_seeds", 1);
                        }
                        default -> {
                            continue;
                        }
                    }
                    level.setBlock(candidate, Blocks.AIR.defaultBlockState(), 3);
                    NpcFarming.plantAt(level, candidate, profile);
                    if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
                    else profile.lastAction = "harvested " + cropId;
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
                if (Math.abs(x) > 499 || Math.abs(z) > 499) continue;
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

    private static boolean buildSmallShelter(ServerLevel level, NpcProfile profile) {
        int baseY = profile.y - 1;
        int x = profile.x;
        int z = profile.z;
        BlockPos floor = new BlockPos(x, baseY, z);

        if (!level.hasChunkAt(floor) || level.getBlockState(floor).isAir()) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy <= 3; dy++) {
                    BlockPos check = new BlockPos(x + dx, baseY + dy, z + dz);
                    if (!level.hasChunkAt(check) || !level.getBlockState(check).isAir()) return false;
                }
            }
        }

        if (!takeAnyLogs(profile, 9)) return false;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(new BlockPos(x + dx, baseY, z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                level.setBlock(new BlockPos(x + dx, baseY + 3, z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                for (int dy = 1; dy <= 2; dy++) {
                    boolean perimeter = Math.abs(dx) == 1 || Math.abs(dz) == 1;
                    boolean doorway = dz == 1 && dx == 0 && dy == 1;
                    if (perimeter && !doorway) {
                        level.setBlock(new BlockPos(x + dx, baseY + dy, z + dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    }
                }
            }
        }

        profile.homeBuilt = true;
        profile.virtualHomePending = false;
        profile.homeX = x;
        profile.homeY = baseY;
        profile.homeZ = z;
        return true;
    }

    static boolean planSmallShelter(NpcProfile profile) {
        if (profile == null || profile.homeBuilt || !takeAnyLogs(profile, 9)) return false;
        profile.homeBuilt = true;
        profile.virtualHomePending = true;
        profile.homeX = profile.x;
        profile.homeY = profile.y - 1;
        profile.homeZ = profile.z;
        profile.lastAction = "planned a shelter while off-screen";
        return true;
    }

    private static boolean materializeVirtualShelter(ServerLevel level, NpcProfile profile) {
        // Search near the saved virtual site because the off-screen Y coordinate may have
        // been approximate. Never overwrite terrain, player builds, fluids or existing blocks.
        for (int radius = 0; radius <= 8; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    int x = profile.homeX + dx;
                    int z = profile.homeZ + dz;
                    if (Math.abs(x) > 499 || Math.abs(z) > 499) continue;
                    BlockPos probe = new BlockPos(x, profile.homeY, z);
                    if (!level.hasChunkAt(probe)) continue;
                    int baseY = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
                    BlockPos floor = new BlockPos(x, baseY, z);
                    if (!isShelterSite(level, floor)) continue;
                    placeShelter(level, floor);
                    profile.homeX = x;
                    profile.homeY = baseY;
                    profile.homeZ = z;
                    profile.virtualHomePending = false;
                    profile.lastAction = "completed an off-screen shelter";
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isShelterSite(ServerLevel level, BlockPos floor) {
        if (!level.hasChunkAt(floor)) return false;
        BlockState ground = level.getBlockState(floor);
        if (ground.isAir() || !ground.getFluidState().isEmpty()) return false;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 1; dy <= 3; dy++) {
                    BlockPos check = floor.offset(dx, dy, dz);
                    if (!level.hasChunkAt(check) || !level.getBlockState(check).isAir()) return false;
                }
            }
        }
        return true;
    }

    private static void placeShelter(ServerLevel level, BlockPos floor) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(floor.offset(dx, 0, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                level.setBlock(floor.offset(dx, 3, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                for (int dy = 1; dy <= 2; dy++) {
                    boolean perimeter = Math.abs(dx) == 1 || Math.abs(dz) == 1;
                    boolean doorway = dz == 1 && dx == 0 && dy == 1;
                    if (perimeter && !doorway) {
                        level.setBlock(floor.offset(dx, dy, dz), Blocks.OAK_PLANKS.defaultBlockState(), 3);
                    }
                }
            }
        }
    }

    private static boolean takeAnyLogs(NpcProfile profile, int count) {
        if (profile == null || count < 0 || profile.totalLogs() < count) return false;
        if (count == 0) return true;

        int remaining = count;
        List<String> keys = new ArrayList<>(profile.inventory.keySet());
        for (String key : keys) {
            if (!(key.endsWith("_log") || key.endsWith("_stem") || key.endsWith("_hyphae"))) continue;
            int take = Math.min(remaining, profile.countItem(key));
            if (take > 0) profile.takeItem(key, take);
            remaining -= take;
            if (remaining <= 0) return true;
        }
        return false;
    }

    static int clamp(int coord) {
        return Math.max(-499, Math.min(498, coord));
    }
}
