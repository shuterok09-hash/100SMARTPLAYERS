package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Material-backed settlement construction beyond private homes.
 *
 * Each NPC gets one profession-specific workplace, then a shared warehouse.
 * A few professions can aspire to an advanced facility once rare supplies exist.
 * Virtual plans consume the same materials as live builds and are materialized only
 * after the planned chunk is already loaded by normal gameplay.
 */
public final class NpcSettlementBuilder {
    private static final String PENDING = "pending";
    private static final String BUILT = "built";
    private static final String RETRY_KEY = "__retry";
    private static final int SEARCH_RADIUS = 18;

    private record Spec(String id, int logs, int stone, int radius, String title) {}

    private static final Map<String, Spec> SPECS = Map.of(
            "farmstead", new Spec("farmstead", 12, 16, 3, "farmstead"),
            "sawmill", new Spec("sawmill", 20, 24, 3, "sawmill"),
            "smithy", new Spec("smithy", 18, 40, 3, "smithy"),
            "workshop", new Spec("workshop", 20, 32, 3, "workshop"),
            "stable", new Spec("stable", 16, 24, 3, "stable"),
            "market", new Spec("market", 16, 24, 3, "market hall"),
            "warehouse", new Spec("warehouse", 20, 32, 3, "warehouse"),
            "enchanting_hall", new Spec("enchanting_hall", 24, 48, 4, "enchanting library"),
            "watchtower", new Spec("watchtower", 16, 40, 3, "watchtower")
    );

    private NpcSettlementBuilder() {}

    public static String primaryFacilityId(NpcProfile profile) {
        if (profile == null) return "";
        return switch (profile.profession == null ? "" : profile.profession) {
            case "farmer" -> "farmstead";
            case "lumberjack" -> "sawmill";
            case "miner" -> "smithy";
            case "hunter" -> "stable";
            case "trader" -> "market";
            case "builder" -> "workshop";
            default -> "workshop";
        };
    }

    private static List<String> facilityOrder(NpcProfile profile) {
        List<String> order = new ArrayList<>();
        order.add(primaryFacilityId(profile));
        order.add("warehouse");
        // Every profession needs a genuine anvil and smithing station for durable gear progression.
        order.add("smithy");
        // Enchanting is a shared late-game progression goal for every profession.
        order.add("enchanting_hall");
        if ("hunter".equals(profile.profession)) order.add("watchtower");
        return order;
    }

    /** The next desired facility, even when the NPC is still collecting its materials. */
    public static String nextDesiredFacilityId(NpcProfile profile) {
        if (profile == null || !profile.homeBuilt || profile.virtualHomePending
                || NpcConstructionManager.active(profile)) return "";
        Map<String, String> sites = sites(profile);
        for (String id : facilityOrder(profile)) {
            String state = sites.get(id);
            if (state == null || state.isBlank()) return id;
            if (state.startsWith(PENDING + "|")) return "";
            if (state.startsWith(BUILT + "|")) continue;
        }
        return "";
    }

    /** Returns the next facility only when its full material budget is available. */
    public static String nextFacilityId(NpcProfile profile) {
        String id = nextDesiredFacilityId(profile);
        return !id.isBlank() && canAfford(profile, id) ? id : "";
    }

    public static int requiredLogsForNext(NpcProfile profile) {
        String id = nextDesiredFacilityId(profile);
        if ("enchanting_hall".equals(id) && !hasEnchantingSpecialSupplies(profile)) return 0;
        Spec spec = SPECS.get(id);
        return spec == null ? 0 : spec.logs();
    }

    public static int requiredStoneForNext(NpcProfile profile) {
        String id = nextDesiredFacilityId(profile);
        if ("enchanting_hall".equals(id) && !hasEnchantingSpecialSupplies(profile)) return 0;
        Spec spec = SPECS.get(id);
        return spec == null ? 0 : spec.stone();
    }

    /** Timber and stone are reserved for the hall only after its rare recipe items are secured. */
    public static boolean hasEnchantingSpecialSupplies(NpcProfile profile) {
        return profile != null
                && profile.countItem("minecraft:bookshelf") >= 15
                && profile.countItem("minecraft:enchanting_table") >= 1
                && profile.countItem("minecraft:diamond") >= 2
                && profile.countItem("minecraft:obsidian") >= 4;
    }

    public static boolean needsConstructionStone(NpcProfile profile) {
        int required = requiredStoneForNext(profile);
        return required > 0 && NpcHouseBuilder.totalStone(profile) < required;
    }

    public static boolean hasBuiltFacility(NpcProfile profile, String id) {
        if (profile == null || id == null) return false;
        String state = sites(profile).get(id);
        return state != null && state.startsWith(BUILT + "|");
    }

    /** Returns the saved world position of a completed facility. */
    public static BlockPos facilityPosition(NpcProfile profile, String id) {
        if (!hasBuiltFacility(profile, id)) return null;
        return decode(sites(profile).get(id));
    }

    /** Standing position immediately outside a completed facility entrance. */
    public static BlockPos facilityWorkPosition(NpcProfile profile, String id) {
        BlockPos base = facilityPosition(profile, id);
        return base == null ? null : base.offset(0, 1, 5);
    }

    public static boolean canAfford(NpcProfile profile, String id) {
        Spec spec = SPECS.get(id);
        if (profile == null || spec == null
                || profile.totalLogs() < spec.logs()
                || NpcHouseBuilder.totalStone(profile) < spec.stone()) return false;
        if ("enchanting_hall".equals(id)) {
            return profile.countItem("minecraft:bookshelf") >= 15
                    && profile.countItem("minecraft:enchanting_table") >= 1
                    && profile.countItem("minecraft:diamond") >= 2
                    && profile.countItem("minecraft:obsidian") >= 4;
        }
        return true;
    }

    /** Plans a facility for an off-screen NPC. Its materials are paid immediately. */
    public static boolean planNextVirtual(NpcProfile profile) {
        String id = nextFacilityId(profile);
        if (id.isBlank()) return false;
        BlockPos site = plannedSite(profile, id);
        if (!consumeMaterials(profile, id)) return false;
        sites(profile).put(id, encode(PENDING, site));
        profile.lastAction = "reserved materials for " + SPECS.get(id).title();
        return true;
    }

    public static boolean isConstructing(NpcProfile profile) {
        return NpcConstructionManager.isFacility(profile);
    }

    public static BlockPos workPosition(NpcProfile profile) {
        return NpcConstructionManager.isFacility(profile)
                ? NpcConstructionManager.workPosition(profile) : null;
    }

    /** Starts or advances one persisted block-by-block workplace build. */
    public static boolean buildNextLive(ServerLevel level, BlockPos current, NpcProfile profile) {
        if (level == null || current == null || profile == null) return false;
        long now = level.getGameTime();

        if (NpcConstructionManager.active(profile)) {
            if (!NpcConstructionManager.isFacility(profile)) return false;
            String id = profile.constructionId;
            BlockPos site = NpcConstructionManager.site(profile);
            if (NpcConstructionManager.advance(level, profile)) {
                sites(profile).put(id, encode(BUILT, site));
                sites(profile).put(RETRY_KEY, Long.toString(now + 1200L));
                profile.lastAction = "completed " + SPECS.get(id).title();
                NpcConstructionManager.clear(profile);
                dev.shuterok.smartplayers.data.SmartPlayersSavedData.get(level.getServer()).changed();
                if ("farmstead".equals(id)) NpcFarming.createFarmPlot(level, profile);
            }
            return true;
        }

        String id = nextFacilityId(profile);
        if (id.isBlank()) return false;
        if (now < retryAt(profile)) return false;

        BlockPos site = findSite(level, profile.homeX, current.getY(), profile.homeZ,
                id, 8, 8 + SEARCH_RADIUS, profile.uuid);
        if (site == null) {
            sites(profile).put(RETRY_KEY, Long.toString(now + 600L));
            profile.lastAction = "no safe plot for " + SPECS.get(id).title()
                    + "; gathering continues while another site is sought";
            return false;
        }
        if (!consumeMaterials(profile, id)) return false;

        NpcConstructionManager.begin(profile, NpcConstructionManager.FACILITY,
                id, site, 0,
                profile.homeStyle == null || profile.homeStyle.isBlank() ? "oak" : profile.homeStyle,
                profile.homeStoneStyle == null || profile.homeStoneStyle.isBlank()
                        ? "cobblestone" : profile.homeStoneStyle,
                false);
        profile.lastAction = "marked a site for " + SPECS.get(id).title();
        dev.shuterok.smartplayers.data.SmartPlayersSavedData.get(level.getServer()).changed();
        return true;
    }

    /** Starts a paid virtual facility only after the planned chunk is naturally loaded. */
    public static boolean materializePending(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || NpcConstructionManager.active(profile)) return false;
        for (Map.Entry<String, String> entry : new ArrayList<>(sites(profile).entrySet())) {
            String id = entry.getKey();
            if (!SPECS.containsKey(id) || entry.getValue() == null
                    || !entry.getValue().startsWith(PENDING + "|")) continue;

            BlockPos planned = decode(entry.getValue());
            if (planned == null || !level.hasChunkAt(planned)) return false;
            long now = level.getGameTime();
            if (now < retryAt(profile)) return false;

            BlockPos site = findSite(level, planned.getX(), planned.getY(), planned.getZ(),
                    id, 0, 6, profile.uuid);
            if (site == null) {
                sites(profile).put(RETRY_KEY, Long.toString(now + 600L));
                profile.lastAction = "paid " + SPECS.get(id).title()
                        + " awaits a clear, naturally loaded site";
                return false;
            }
            NpcConstructionManager.begin(profile, NpcConstructionManager.FACILITY,
                    id, site, 0,
                    profile.homeStyle == null || profile.homeStyle.isBlank() ? "oak" : profile.homeStyle,
                    profile.homeStoneStyle == null || profile.homeStoneStyle.isBlank()
                            ? "cobblestone" : profile.homeStoneStyle,
                    false);
            profile.lastAction = "arrived at a paid " + SPECS.get(id).title() + " site";
            dev.shuterok.smartplayers.data.SmartPlayersSavedData.get(level.getServer()).changed();
            return true;
        }
        return false;
    }

    private static long retryAt(NpcProfile profile) {
        try {
            return Long.parseLong(sites(profile).getOrDefault(RETRY_KEY, "0"));
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    private static Map<String, String> sites(NpcProfile profile) {
        if (profile.structureSites == null) profile.structureSites = new HashMap<>();
        return profile.structureSites;
    }

    private static String encode(String state, BlockPos pos) {
        return state + "|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ();
    }

    private static BlockPos decode(String encoded) {
        try {
            String[] parts = encoded.split("\\|");
            if (parts.length != 4) return null;
            return new BlockPos(Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static BlockPos plannedSite(NpcProfile profile, String id) {
        int direction = Math.floorMod((profile.uuid == null ? 0 : profile.uuid.hashCode())
                ^ id.hashCode(), 4);
        int distance = 10 + Math.floorMod(id.hashCode(), 4);
        int dx = direction == 0 ? distance : direction == 2 ? -distance : 0;
        int dz = direction == 1 ? distance : direction == 3 ? -distance : 0;
        return new BlockPos(profile.homeX + dx, profile.homeY, profile.homeZ + dz);
    }

    /** Exposes deterministic site selection for integration tests and settlement map previews. */
    public static BlockPos previewSite(ServerLevel level, int centerX, int referenceY,
                                       int centerZ, String id, int minRadius, int maxRadius,
                                       String stableId) {
        return findSite(level, centerX, referenceY, centerZ, id, minRadius, maxRadius, stableId);
    }

    private static BlockPos findSite(ServerLevel level, int centerX, int referenceY, int centerZ,
                                     String id, int minRadius, int maxRadius, String stableId) {
        Spec spec = SPECS.get(id);
        if (spec == null) return null;
        List<int[]> offsets = new ArrayList<>();
        for (int ring = minRadius; ring <= maxRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == ring) offsets.add(new int[]{dx, dz});
                }
            }
        }
        int rotation = Math.floorMod(stableId == null ? 0 : stableId.hashCode(), 4);
        offsets.sort(Comparator.comparingInt(offset -> {
            int dx = offset[0], dz = offset[1];
            int preferred = switch (rotation) {
                case 0 -> dz >= 0 ? 0 : 1;
                case 1 -> dx >= 0 ? 0 : 1;
                case 2 -> dz <= 0 ? 0 : 1;
                default -> dx <= 0 ? 0 : 1;
            };
            return preferred * 1000 + Math.abs(dx) + Math.abs(dz);
        }));

        int radius = spec.radius();
        for (int[] offset : offsets) {
            int x = centerX + offset[0], z = centerZ + offset[1];
            var border = level.getWorldBorder();
            if (!border.isWithinBounds(new BlockPos(x - radius, referenceY, z - radius))
                    || !border.isWithinBounds(new BlockPos(x + radius, referenceY, z + radius))) continue;
            if ("farmstead".equals(id) && !hasNearbySourceWater(level, x, referenceY, z, 10)) continue;
            BlockPos site = flatClearSite(level, x, referenceY, z, radius);
            if (site != null) return site;
        }
        return null;
    }

    private static boolean hasNearbySourceWater(ServerLevel level, int centerX, int referenceY,
                                                int centerZ, int range) {
        for (int dx = -range; dx <= range; dx++) {
            for (int dz = -range; dz <= range; dz++) {
                for (int dy = -3; dy <= 2; dy++) {
                    BlockPos water = new BlockPos(centerX + dx, referenceY + dy, centerZ + dz);
                    if (!level.hasChunkAt(water)) continue;
                    BlockState state = level.getBlockState(water);
                    if (state.is(Blocks.WATER) && state.getFluidState().isSource()) return true;
                }
            }
        }
        return false;
    }

    private static BlockPos flatClearSite(ServerLevel level, int centerX, int referenceY,
                                          int centerZ, int radius) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                BlockPos probe = new BlockPos(centerX + dx, referenceY, centerZ + dz);
                if (!level.hasChunkAt(probe)) return null;
                int groundY = findNaturalGroundY(level, centerX + dx, referenceY, centerZ + dz);
                if (groundY < level.getMinY()) return null;
                BlockPos groundPos = new BlockPos(centerX + dx, groundY, centerZ + dz);
                if (dev.shuterok.smartplayers.data.SmartPlayersSavedData.get(level.getServer())
                        .isPlayerPlacedBlock(level.dimension().identifier().toString(), groundPos)) return null;
                BlockState ground = level.getBlockState(groundPos);
                if (ground.isAir() || ground.is(Blocks.BARRIER)
                        || !ground.getFluidState().isEmpty()) return null;
                minY = Math.min(minY, groundY);
                maxY = Math.max(maxY, groundY);
            }
        }
        // Cut back up to three blocks of natural slope, using the lowest point as the finished floor.
        if (maxY - minY > 3) return null;
        int baseY = minY;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = 1; dy <= 9; dy++) {
                    BlockPos check = new BlockPos(centerX + dx, baseY + dy, centerZ + dz);
                    if (!level.hasChunkAt(check)) return null;
                    BlockState state = level.getBlockState(check);
                    if (!state.isAir()
                            && !NpcConstructionManager.canClearNaturalBlock(level, check, state)) return null;
                }
            }
        }
        return new BlockPos(centerX, baseY, centerZ);
    }

    private static int findNaturalGroundY(ServerLevel level, int x, int referenceY, int z) {
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        int minimum = Math.max(level.getMinY(), referenceY - 16);
        while (y > minimum) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.hasChunkAt(pos)) return level.getMinY();
            BlockState state = level.getBlockState(pos);
            if (state.is(Blocks.BARRIER) || !state.getFluidState().isEmpty()) return level.getMinY();
            if (NpcConstructionManager.isNaturalOvergrowth(level, pos, state)) {
                y--;
                continue;
            }
            if (!state.isAir()) return y;
            y--;
        }
        return level.getMinY();
    }

    private static boolean consumeMaterials(NpcProfile profile, String id) {
        Spec spec = SPECS.get(id);
        if (spec == null || !canAfford(profile, id)) return false;
        if (!takeLogs(profile, spec.logs()) || !takeStone(profile, spec.stone())) return false;
        if ("enchanting_hall".equals(id)) {
            profile.takeItem("minecraft:bookshelf", 8);
            profile.takeItem("minecraft:enchanting_table", 1);
            profile.takeItem("minecraft:diamond", 2);
            profile.takeItem("minecraft:obsidian", 4);
        }
        return true;
    }

    private static boolean takeLogs(NpcProfile profile, int count) {
        int remaining = count;
        for (String id : new ArrayList<>(profile.itemIds())) {
            if (!(id.endsWith("_log") || id.endsWith("_stem") || id.endsWith("_hyphae"))) continue;
            int take = Math.min(remaining, Math.max(0, profile.countItem(id)));
            if (take > 0) profile.takeItem(id, take);
            remaining -= take;
            if (remaining <= 0) return true;
        }
        return remaining <= 0;
    }

    private static boolean takeStone(NpcProfile profile, int count) {
        int remaining = count;
        for (String id : List.of("minecraft:cobblestone", "minecraft:stone",
                "minecraft:stone_bricks", "minecraft:deepslate_bricks", "minecraft:deepslate")) {
            int take = Math.min(remaining, Math.max(0, profile.countItem(id)));
            if (take > 0) profile.takeItem(id, take);
            remaining -= take;
            if (remaining <= 0) return true;
        }
        return remaining <= 0;
    }

    private static void placeFacility(ServerLevel level, BlockPos base, String id, NpcProfile profile) {
        Spec spec = SPECS.get(id);
        int radius = spec.radius();
        String woodStyle = profile.homeStyle == null || profile.homeStyle.isBlank()
                ? "oak" : profile.homeStyle;
        String stoneStyle = profile.homeStoneStyle == null || profile.homeStoneStyle.isBlank()
                ? "cobblestone" : profile.homeStoneStyle;
        String logSuffix = ("crimson".equals(woodStyle) || "warped".equals(woodStyle))
                ? "_stem" : "_log";
        Block log = block("minecraft:" + woodStyle + logSuffix, Blocks.OAK_LOG);
        Block planks = block("minecraft:" + woodStyle + "_planks", Blocks.OAK_PLANKS);
        Block stairs = block("minecraft:" + woodStyle + "_stairs", Blocks.OAK_STAIRS);
        Block fence = block("minecraft:" + woodStyle + "_fence", Blocks.OAK_FENCE);
        Block door = block("minecraft:" + woodStyle + "_door", Blocks.OAK_DOOR);
        BlockState floor = planks.defaultBlockState();
        BlockState stone = block("minecraft:" + stoneStyle, Blocks.COBBLESTONE).defaultBlockState();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean edge = Math.abs(dx) == radius || Math.abs(dz) == radius;
                level.setBlock(base.offset(dx, 0, dz), edge ? stone : floor, 3);
                if (!edge) continue;
                for (int dy = 1; dy <= 3; dy++) {
                    boolean doorway = dx == 0 && dz == radius && dy <= 2;
                    boolean window = dy == 2 && (Math.abs(dx) == radius && dz == 0
                            || Math.abs(dz) == radius && Math.abs(dx) == 1);
                    BlockState wall = window ? fence.defaultBlockState()
                            : (Math.abs(dx) == radius && Math.abs(dz) == radius
                                ? log.defaultBlockState() : floor);
                    if (!doorway) level.setBlock(base.offset(dx, dy, dz), wall, 3);
                }
            }
        }
        placeDoor(level, base.offset(0, 1, radius), door);

        for (int inset = 0; inset <= radius; inset++) {
            int z = radius - inset;
            int y = 4 + inset;
            for (int x = -radius + inset; x <= radius - inset; x++) {
                level.setBlock(base.offset(x, y, z),
                        stairs.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH), 3);
                level.setBlock(base.offset(x, y, -z),
                        stairs.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH), 3);
            }
        }

        placeWorkstations(level, base, id, fence);
        if ("farmstead".equals(id)) createNearbyCropRows(level, base, profile);
    }

    private static void placeWorkstations(ServerLevel level, BlockPos base, String id, Block fence) {
        switch (id) {
            case "farmstead" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.COMPOSTER.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.BARREL.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, 0), Blocks.CAMPFIRE.defaultBlockState(), 3);
            }
            case "sawmill" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.STONECUTTER.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, -1), Blocks.BARREL.defaultBlockState(), 3);
            }
            case "smithy" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.BLAST_FURNACE.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.ANVIL.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, -1), Blocks.GRINDSTONE.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, -2), Blocks.SMITHING_TABLE.defaultBlockState(), 3);
            }
            case "workshop" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.STONECUTTER.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, -1), Blocks.LOOM.defaultBlockState(), 3);
            }
            case "stable" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.COMPOSTER.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.BARREL.defaultBlockState(), 3);
                for (int x = -2; x <= 2; x++) {
                    level.setBlock(base.offset(x, 1, 1), fence.defaultBlockState(), 3);
                }
                level.setBlock(base.offset(0, 1, 1), block("minecraft:" + woodStyleGate(fence),
                        Blocks.OAK_FENCE_GATE).defaultBlockState(), 3);
            }
            case "market" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.BARREL.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.BARREL.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, -1), Blocks.BELL.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 1, 0), Blocks.LECTERN.defaultBlockState(), 3);
            }
            case "warehouse" -> {
                level.setBlock(base.offset(-1, 1, -1), Blocks.CHEST.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, -1), Blocks.CHEST.defaultBlockState(), 3);
                level.setBlock(base.offset(-1, 1, 1), Blocks.BARREL.defaultBlockState(), 3);
                level.setBlock(base.offset(1, 1, 1), Blocks.BARREL.defaultBlockState(), 3);
            }
            case "enchanting_hall" -> {
                level.setBlock(base.offset(0, 1, 0), Blocks.ENCHANTING_TABLE.defaultBlockState(), 3);
                for (BlockPos shelf : List.of(
                        base.offset(-2, 1, 0), base.offset(2, 1, 0),
                        base.offset(0, 1, -2), base.offset(0, 1, 2),
                        base.offset(-2, 1, -2), base.offset(2, 1, -2),
                        base.offset(-2, 1, 2), base.offset(2, 1, 2),
                        base.offset(-2, 1, -1), base.offset(-2, 1, 1),
                        base.offset(2, 1, -1), base.offset(2, 1, 1),
                        base.offset(-1, 1, -2), base.offset(1, 1, -2),
                        base.offset(-1, 1, 2))) {
                    level.setBlock(shelf, Blocks.BOOKSHELF.defaultBlockState(), 3);
                }
            }
            case "watchtower" -> {
                level.setBlock(base.offset(0, 1, 0), Blocks.LADDER.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 2, 0), Blocks.LADDER.defaultBlockState(), 3);
                level.setBlock(base.offset(0, 3, 0), Blocks.LADDER.defaultBlockState(), 3);
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        if (Math.abs(dx) == 2 || Math.abs(dz) == 2) {
                            level.setBlock(base.offset(dx, 4, dz), Blocks.COBBLESTONE_WALL.defaultBlockState(), 3);
                        }
                    }
                }
            }
        }
    }

    private static String woodStyleGate(Block fence) {
        // The matching gate is derived from the fence block's registry key.
        String path = BuiltInRegistries.BLOCK.getKey(fence).getPath();
        return path.endsWith("_fence") ? path.substring(0, path.length() - 6) + "_fence_gate"
                : "oak_fence_gate";
    }

    private static void createNearbyCropRows(ServerLevel level, BlockPos base, NpcProfile profile) {
        BlockPos water = null;
        for (int dx = -6; dx <= 6 && water == null; dx++) {
            for (int dz = -6; dz <= 6 && water == null; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos candidate = base.offset(dx, dy, dz);
                    if (level.hasChunkAt(candidate) && level.getBlockState(candidate).is(Blocks.WATER)
                            && level.getBlockState(candidate).getFluidState().isSource()) {
                        water = candidate;
                        break;
                    }
                }
            }
        }
        if (water == null) return;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                BlockPos soil = new BlockPos(water.getX() + dx, water.getY() - 1, water.getZ() + dz);
                BlockPos crop = soil.above();
                if (!level.hasChunkAt(soil) || !level.getBlockState(crop).isAir()) continue;
                BlockState ground = level.getBlockState(soil);
                if (!ground.is(Blocks.DIRT) && !ground.is(Blocks.GRASS_BLOCK)) continue;
                level.setBlock(soil, Blocks.FARMLAND.defaultBlockState(), 3);
                NpcFarming.plantAt(level, crop, profile);
            }
        }
    }

    private static void placeDoor(ServerLevel level, BlockPos pos, Block door) {
        BlockState lower = door.defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.SOUTH)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER)
                .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
                .setValue(DoorBlock.OPEN, false)
                .setValue(DoorBlock.POWERED, false);
        level.setBlock(pos, lower, 3);
        level.setBlock(pos.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 3);
    }

    private static Block block(String id, Block fallback) {
        try {
            Block value = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
            return value == Blocks.AIR ? fallback : value;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

}
