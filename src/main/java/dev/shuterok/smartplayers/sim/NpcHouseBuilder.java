package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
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
import java.util.List;
import java.util.Map;

/**
 * Shared live/virtual house progression. Virtual plans reserve the same real materials
 * as a live build; the structure is placed only after its chunk is already loaded.
 */
public final class NpcHouseBuilder {
    public static final int MAX_TIER = 4;
    private static final int MAX_SITE_RADIUS = 18;

    private NpcHouseBuilder() {
    }

    public static int effectiveTier(NpcProfile profile) {
        if (profile == null) return 0;
        // Saves created before house tiers existed already have the original wooden hut.
        return Math.max(Math.max(0, profile.homeTier), profile.homeBuilt ? 1 : 0);
    }

    public static int nextAffordableTier(NpcProfile profile) {
        if (profile == null || profile.virtualHomePending || NpcConstructionManager.active(profile)) return 0;
        int tier = effectiveTier(profile);
        if (tier >= MAX_TIER) return 0;
        int next = tier + 1;
        return hasMaterials(profile, next) ? next : 0;
    }

    public static int requiredLogsForNextTier(NpcProfile profile) {
        if (profile == null) return 0;
        return switch (effectiveTier(profile) + 1) {
            case 1 -> 14;
            case 2 -> 32;
            case 3 -> 44;
            case 4 -> 64;
            default -> 0;
        };
    }

    public static int requiredStoneForNextTier(NpcProfile profile) {
        if (profile == null) return 0;
        return switch (effectiveTier(profile) + 1) {
            case 2 -> 24;
            case 3 -> 72;
            case 4 -> 128;
            default -> 0;
        };
    }

    public static boolean hasMaterials(NpcProfile profile, int tier) {
        if (profile == null) return false;
        return switch (tier) {
            case 1 -> profile.totalLogs() >= 14;
            case 2 -> profile.totalLogs() >= 32 && totalStone(profile) >= 24;
            case 3 -> profile.totalLogs() >= 44 && totalStone(profile) >= 72;
            case 4 -> profile.totalLogs() >= 64 && totalStone(profile) >= 128
                    && profile.countItem("minecraft:iron_ingot") >= 8;
            default -> false;
        };
    }

    /**
     * Off-screen progression is a material-backed plan, not a free structure.
     * The saved home coordinates become the reserved site for the pending build.
     */
    public static boolean planNextVirtual(NpcProfile profile) {
        if (profile == null || profile.virtualHomePending) return false;
        int previousTier = effectiveTier(profile);
        int nextTier = previousTier + 1;
        if (nextTier > MAX_TIER || !hasMaterials(profile, nextTier)) return false;
        profile.homeArchitecture = resolveArchitecture(profile, previousTier == 0);
        String woodStyle = profile.homeStyle == null || profile.homeStyle.isBlank()
                ? chooseWoodStyle(profile) : profile.homeStyle;
        String stoneStyle = chooseStoneStyle(profile);
        if (!consumeMaterials(profile, nextTier, stoneStyle)) return false;

        BlockPos planned = virtualSite(profile, previousTier, nextTier);
        profile.homeTier = nextTier;
        profile.homeFurnished = false;
        profile.homeStyle = woodStyle;
        profile.homeStoneStyle = stoneStyle;
        profile.homeBuilt = true;
        profile.virtualHomePending = true;
        profile.homeX = planned.getX();
        profile.homeY = planned.getY();
        profile.homeZ = planned.getZ();
        profile.lastAction = nextTier == 1
                ? "planned a starter wooden hut"
                : "planned a house upgrade to tier " + nextTier;
        return true;
    }

    /**
     * Builds the next tier on a safe, already-loaded, reasonably flat site.
     * Upgrades are built beside the previous home so the settlement grows naturally;
     * existing buildings are never cleared or overwritten.
     */
    public static boolean isConstructing(NpcProfile profile) {
        return NpcConstructionManager.isHouse(profile);
    }

    public static BlockPos workPosition(NpcProfile profile) {
        return NpcConstructionManager.isHouse(profile)
                ? NpcConstructionManager.workPosition(profile) : null;
    }

    /** Starts or advances one small, persisted slice of the real construction. */
    public static boolean buildNextLive(ServerLevel level, BlockPos current, NpcProfile profile) {
        if (level == null || current == null || profile == null || profile.virtualHomePending) return false;
        long now = level.getGameTime();

        if (NpcConstructionManager.active(profile)) {
            if (!NpcConstructionManager.isHouse(profile)) return false;
            BlockPos site = NpcConstructionManager.site(profile);
            int tier = profile.constructionTier;
            String woodStyle = profile.constructionWoodStyle;
            String stoneStyle = profile.constructionStoneStyle;
            if (NpcConstructionManager.advance(level, profile)) {
                saveBuiltHome(profile, site, tier, woodStyle, stoneStyle);
                profile.nextHomeBuildAttempt = now + 1200L;
                NpcConstructionManager.clear(profile);
                SmartPlayersSavedData.get(level.getServer()).changed();
            }
            return true;
        }

        if (now < profile.nextHomeBuildAttempt) return false;
        int previousTier = effectiveTier(profile);
        int nextTier = previousTier + 1;
        if (nextTier > MAX_TIER || !hasMaterials(profile, nextTier)) return false;

        int centerX = previousTier == 0 ? current.getX() : profile.homeX;
        int centerZ = previousTier == 0 ? current.getZ() : profile.homeZ;
        int minRadius = previousTier == 0 ? 0
                : footprintRadius(previousTier) + footprintRadius(nextTier) + 4;
        BlockPos site = findSite(level, centerX, current.getY(), centerZ,
                nextTier, minRadius, minRadius + MAX_SITE_RADIUS, profile.uuid);
        if (site == null) {
            profile.nextHomeBuildAttempt = now + 600L;
            profile.lastAction = "could not find a safe house site; continuing to gather";
            return false;
        }

        String siteBiome = profile.biomeId;
        if (previousTier == 0) {
            siteBiome = level.getBiome(site).unwrapKey()
                    .map(key -> key.identifier().toString()).orElse(profile.biomeId);
            profile.homeArchitecture = NpcHouseArchitecture.forBiome(siteBiome).id();
        } else {
            profile.homeArchitecture = resolveArchitecture(profile, false);
        }
        String woodStyle = profile.homeStyle == null || profile.homeStyle.isBlank()
                ? chooseWoodStyle(profile, siteBiome) : profile.homeStyle;
        String stoneStyle = nextTier >= 2 ? chooseStoneStyle(profile)
                : (profile.homeStoneStyle == null || profile.homeStoneStyle.isBlank()
                    ? chooseStoneStyle(profile) : profile.homeStoneStyle);
        if (!consumeMaterials(profile, nextTier, stoneStyle)) return false;
        boolean useGlass = takeOptionalWindows(profile, nextTier);
        NpcConstructionManager.begin(profile, NpcConstructionManager.HOUSE,
                Integer.toString(nextTier), site, nextTier, woodStyle, stoneStyle, useGlass);
        profile.lastAction = "marked a site for " + tierName(nextTier);
        SmartPlayersSavedData.get(level.getServer()).changed();
        return true;
    }

    /** Starts a previously paid virtual build when its target chunk is naturally loaded. */
    public static boolean materializeVirtualHome(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.virtualHomePending
                || NpcConstructionManager.active(profile)) return false;
        long now = level.getGameTime();
        if (now < profile.nextHomeBuildAttempt) return false;
        int tier = Math.max(1, Math.min(MAX_TIER, effectiveTier(profile)));
        BlockPos site = findSite(level, profile.homeX, profile.homeY, profile.homeZ,
                tier, 0, 8, profile.uuid);
        if (site == null) {
            profile.nextHomeBuildAttempt = now + 600L;
            profile.lastAction = "virtual house site is blocked; waiting for a clear area";
            return false;
        }
        if (profile.homeArchitecture == null || profile.homeArchitecture.isBlank()) {
            profile.homeArchitecture = NpcHouseArchitecture.forBiome(profile.biomeId).id();
        }
        String woodStyle = profile.homeStyle == null || profile.homeStyle.isBlank()
                ? chooseWoodStyle(profile) : profile.homeStyle;
        String stoneStyle = profile.homeStoneStyle == null || profile.homeStoneStyle.isBlank()
                ? "cobblestone" : profile.homeStoneStyle;
        boolean useGlass = takeOptionalWindows(profile, tier);
        NpcConstructionManager.begin(profile, NpcConstructionManager.HOUSE,
                Integer.toString(tier), site, tier, woodStyle, stoneStyle, useGlass);
        profile.virtualHomePending = false;
        profile.lastAction = "arrived at a paid virtual house site and started clearing it";
        SmartPlayersSavedData.get(level.getServer()).changed();
        return true;
    }

    private static void saveBuiltHome(NpcProfile profile, BlockPos site, int tier,
                                      String woodStyle, String stoneStyle) {
        profile.homeBuilt = true;
        profile.virtualHomePending = false;
        profile.homeFurnished = false;
        profile.homeTier = tier;
        profile.homeStyle = woodStyle;
        profile.homeStoneStyle = stoneStyle;
        profile.homeX = site.getX();
        profile.homeY = site.getY();
        profile.homeZ = site.getZ();
    }

    private static BlockPos virtualSite(NpcProfile profile, int previousTier, int nextTier) {
        if (previousTier <= 0) return new BlockPos(profile.x, profile.y - 1, profile.z);
        int distance = footprintRadius(previousTier) + footprintRadius(nextTier) + 4;
        int direction = Math.floorMod((profile.uuid == null ? 0 : profile.uuid.hashCode()) + nextTier, 4);
        int dx = direction == 0 ? distance : direction == 2 ? -distance : 0;
        int dz = direction == 1 ? distance : direction == 3 ? -distance : 0;
        int x = clampWorld(profile.homeX + dx);
        int z = clampWorld(profile.homeZ + dz);
        return new BlockPos(x, profile.homeY, z);
    }

    private static BlockPos findSite(ServerLevel level, int centerX, int referenceY, int centerZ,
                                     int tier, int minRadius, int maxRadius, String stableId) {
        int radius = footprintRadius(tier);
        int extent = radius + 1;
        int rotation = Math.floorMod(stableId == null ? 0 : stableId.hashCode(), 4);
        List<int[]> offsets = new ArrayList<>();
        for (int ring = Math.max(0, minRadius); ring <= maxRadius; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) == ring) offsets.add(new int[]{dx, dz});
                }
            }
        }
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

        for (int[] offset : offsets) {
            int x = centerX + offset[0];
            int z = centerZ + offset[1];
            var border = level.getWorldBorder();
            if (!border.isWithinBounds(new BlockPos(x - extent, referenceY, z - extent))
                    || !border.isWithinBounds(new BlockPos(x + extent, referenceY, z + extent))) continue;
            BlockPos site = flatClearSite(level, x, referenceY, z, radius, tier);
            if (site != null) return site;
        }
        return null;
    }

    private static BlockPos flatClearSite(ServerLevel level, int centerX, int referenceY,
                                          int centerZ, int radius, int tier) {
        int extent = radius + 1;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int dx = -extent; dx <= extent; dx++) {
            for (int dz = -extent; dz <= extent; dz++) {
                BlockPos probe = new BlockPos(centerX + dx, referenceY, centerZ + dz);
                if (!level.hasChunkAt(probe)) return null;
                int groundY = findNaturalGroundY(level, centerX + dx, referenceY, centerZ + dz);
                if (groundY < level.getMinY()) return null;
                BlockPos groundPos = new BlockPos(centerX + dx, groundY, centerZ + dz);
                if (SmartPlayersSavedData.get(level.getServer()).isPlayerPlacedBlock(
                        level.dimension().identifier().toString(), groundPos)) return null;
                BlockState ground = level.getBlockState(groundPos);
                if (ground.isAir() || ground.is(Blocks.BARRIER) || !ground.getFluidState().isEmpty()) return null;
                minY = Math.min(minY, groundY);
                maxY = Math.max(maxY, groundY);
            }
        }
        // Cut back up to three blocks of natural slope, using the lowest point as the finished floor.
        if (maxY - minY > 3) return null;
        int baseY = minY;
        int maxBuildHeight = wallHeight(tier) + roofHeight(tier) + 2;
        for (int dx = -extent; dx <= extent; dx++) {
            for (int dz = -extent; dz <= extent; dz++) {
                for (int dy = 1; dy <= maxBuildHeight; dy++) {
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

    private static void placeHouse(ServerLevel level, BlockPos base, int tier,
                                   String woodStyle, String stoneStyle, NpcProfile profile) {
        int radius = footprintRadius(tier);
        int height = wallHeight(tier);
        String woodLogSuffix = ("crimson".equals(woodStyle) || "warped".equals(woodStyle))
                ? "_stem" : "_log";
        Block log = block("minecraft:" + woodStyle + woodLogSuffix, Blocks.OAK_LOG);
        Block planks = block("minecraft:" + woodStyle + "_planks", Blocks.OAK_PLANKS);
        Block stairs = block("minecraft:" + woodStyle + "_stairs", Blocks.OAK_STAIRS);
        Block fence = block("minecraft:" + woodStyle + "_fence", Blocks.OAK_FENCE);
        Block door = block("minecraft:" + woodStyle + "_door", Blocks.OAK_DOOR);
        BlockState wall = planks.defaultBlockState();
        BlockState stoneState = stonePalette(stoneStyle);
        BlockState foundation = foundationPalette(stoneStyle, tier);
        boolean useGlass = takeOptionalWindows(profile, tier);

        // A proper floor makes each house feel finished rather than an empty shell.
        for (int dx = -radius + 1; dx <= radius - 1; dx++) {
            for (int dz = -radius + 1; dz <= radius - 1; dz++) {
                level.setBlock(base.offset(dx, 0, dz), wall, 3);
            }
        }

        // Raised foundation and visible exterior walls.
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean perimeter = Math.abs(dx) == radius || Math.abs(dz) == radius;
                if (perimeter) {
                    level.setBlock(base.offset(dx, 0, dz), foundation, 3);
                    for (int dy = 1; dy <= height; dy++) {
                        if (isDoorOpening(dx, dz, dy, radius)) continue;
                        if (isWindow(dx, dz, dy, radius, tier)) {
                            Block window = useGlass ? Blocks.GLASS_PANE : fence;
                            level.setBlock(base.offset(dx, dy, dz), window.defaultBlockState(), 3);
                            continue;
                        }
                        boolean corner = Math.abs(dx) == radius && Math.abs(dz) == radius;
                        if (corner && (dy == 1 || dy == height)) {
                            level.setBlock(base.offset(dx, dy, dz), log.defaultBlockState(), 3);
                        } else if (tier >= 3 && dy <= stoneWallLayers(tier)) {
                            level.setBlock(base.offset(dx, dy, dz), stoneState, 3);
                        } else {
                            level.setBlock(base.offset(dx, dy, dz), wall, 3);
                        }
                    }
                }
            }
        }

        placeDoor(level, base.offset(0, 1, radius), door);
        placeRoof(level, base, radius, height, stairs, planks, tier);

        // A small covered porch, scaled with the house instead of an empty cube.
        if (tier >= 2) {
            BlockPos porch = base.offset(0, 0, radius + 1);
            for (int dx = -1; dx <= 1; dx++) {
                level.setBlock(porch.offset(dx, 0, 0), foundation, 3);
                // Leave the central approach in front of the door unobstructed.
                if (dx != 0) level.setBlock(porch.offset(dx, 1, 0), log.defaultBlockState(), 3);
            }
            level.setBlock(porch.offset(0, 2, 0), planks.defaultBlockState(), 3);
        }

        if (tier >= 3) {
            // A compact chimney and corner buttresses make stone tiers visually distinct.
            int back = -radius + 1;
            int chimneyBaseY = NpcRoofGeometry.roofY(radius, height, back) + 1;
            for (int dy = chimneyBaseY; dy < chimneyBaseY + 3; dy++) {
                level.setBlock(base.offset(radius - 1, dy, back), stoneState, 3);
            }
        }

        if (tier == 4) {
            // Iron detailing is reserved for the top tier.
            for (int dx : new int[]{-2, 2}) {
                level.setBlock(base.offset(dx, 2, radius), Blocks.IRON_BARS.defaultBlockState(), 3);
            }
            for (int dx = -1; dx <= 1; dx++) {
                level.setBlock(base.offset(dx, height, radius + 1), fence.defaultBlockState(), 3);
            }
        }
    }

    private static void placeRoof(ServerLevel level, BlockPos base, int radius, int wallHeight,
                                  Block stairs, Block planks, int tier) {
        BlockState gable = planks.defaultBlockState();
        for (NpcRoofGeometry.Cell cell : NpcRoofGeometry.gable(radius, wallHeight)) {
            BlockState state = switch (cell.part()) {
                case GABLE_WALL, RIDGE, FLAT_DECK, PARAPET -> gable;
                case NORTH_SLOPE, SOUTH_SLOPE -> stairs.defaultBlockState()
                        .setValue(StairBlock.FACING, NpcRoofGeometry.stairFacing(cell.part()));
            };
            level.setBlock(base.offset(cell.x(), cell.y(), cell.z()), state, 3);
        }
    }

    private static void placeDoor(ServerLevel level, BlockPos pos, Block door) {
        BlockState lower = door.defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.SOUTH)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER)
                .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
                .setValue(DoorBlock.OPEN, false)
                .setValue(DoorBlock.POWERED, false);
        BlockState upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        level.setBlock(pos, lower, 3);
        level.setBlock(pos.above(), upper, 3);
    }

    private static boolean isDoorOpening(int dx, int dz, int dy, int radius) {
        return dx == 0 && dz == radius && dy <= 2;
    }

    private static boolean isWindow(int dx, int dz, int dy, int radius, int tier) {
        if (dy != 2) return false;
        if (Math.abs(dx) == radius && dz == 0) return true;
        return tier >= 2 && Math.abs(dz) == radius && Math.abs(dx) == 1;
    }

    private static boolean takeOptionalWindows(NpcProfile profile, int tier) {
        int desired = tier * 2;
        if (profile.countItem("minecraft:glass_pane") >= desired) {
            profile.takeItem("minecraft:glass_pane", desired);
            return true;
        }
        if (profile.countItem("minecraft:glass") >= Math.max(1, tier)) {
            profile.takeItem("minecraft:glass", Math.max(1, tier));
            return true;
        }
        return false;
    }

    private static BlockState foundationPalette(String stoneStyle, int tier) {
        if (tier >= 2) return block("minecraft:" + stoneStyle,
                Blocks.COBBLESTONE).defaultBlockState();
        return Blocks.OAK_PLANKS.defaultBlockState();
    }

    private static BlockState stonePalette(String stoneStyle) {
        return block("minecraft:" + stoneStyle, Blocks.COBBLESTONE).defaultBlockState();
    }

    private static String chooseStoneStyle(NpcProfile profile) {
        String[] palette = {
                "stone_bricks", "deepslate_bricks", "cobblestone", "stone", "deepslate"
        };
        String preferred = "cobblestone";
        int bestCount = 0;
        for (String id : palette) {
            int amount = profile.countItem("minecraft:" + id);
            if (amount > bestCount) {
                preferred = id;
                bestCount = amount;
            }
        }
        return preferred;
    }

    private static boolean consumeMaterials(NpcProfile profile, int tier, String stoneStyle) {
        if (!hasMaterials(profile, tier)) return false;
        int logs = switch (tier) {
            case 1 -> 14;
            case 2 -> 32;
            case 3 -> 44;
            case 4 -> 64;
            default -> 0;
        };
        if (!takeLogs(profile, logs)) return false;
        int stone = switch (tier) {
            case 2 -> 24;
            case 3 -> 72;
            case 4 -> 128;
            default -> 0;
        };
        if (stone > 0 && !takeStone(profile, stone, stoneStyle)) return false;
        if (tier == 4 && !profile.takeItem("minecraft:iron_ingot", 8)) return false;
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

    private static boolean takeStone(NpcProfile profile, int count, String preferredStyle) {
        int remaining = count;
        List<String> ids = new ArrayList<>();
        if (preferredStyle != null && !preferredStyle.isBlank()) {
            ids.add("minecraft:" + preferredStyle);
        }
        for (String id : List.of("minecraft:stone_bricks", "minecraft:deepslate_bricks",
                "minecraft:cobblestone", "minecraft:stone", "minecraft:deepslate")) {
            if (!ids.contains(id)) ids.add(id);
        }
        for (String id : ids) {
            int take = Math.min(remaining, Math.max(0, profile.countItem(id)));
            if (take > 0) profile.takeItem(id, take);
            remaining -= take;
            if (remaining <= 0) return true;
        }
        return remaining <= 0;
    }

    public static int totalStone(NpcProfile profile) {
        return profile.countItem("minecraft:stone_bricks") + profile.countItem("minecraft:deepslate_bricks")
                + profile.countItem("minecraft:stone") + profile.countItem("minecraft:cobblestone")
                + profile.countItem("minecraft:deepslate");
    }

    private static String resolveArchitecture(NpcProfile profile, boolean newHome) {
        if (profile.homeArchitecture != null && !profile.homeArchitecture.isBlank()) {
            return NpcHouseArchitecture.byId(profile.homeArchitecture).id();
        }
        // Pre-architecture saves already contain the classic gabled cottage.
        if (!newHome && (profile.homeBuilt || effectiveTier(profile) > 0)) {
            return NpcHouseArchitecture.byId("temperate_cottage").id();
        }
        return NpcHouseArchitecture.forBiome(profile.biomeId).id();
    }

    private static String chooseWoodStyle(NpcProfile profile) {
        return chooseWoodStyle(profile, profile.biomeId);
    }

    private static String chooseWoodStyle(NpcProfile profile, String biomeId) {
        String biomeLog = NpcBiomeResources.logForBiome(biomeId);
        if (!biomeLog.isBlank() && profile.countItem(biomeLog) > 0) {
            String path = biomeLog.substring(biomeLog.indexOf(':') + 1);
            String suffix = path.endsWith("_log") ? "_log" : "_stem";
            return path.substring(0, path.length() - suffix.length());
        }
        return profile.itemIds().stream()
                .filter(id -> id.endsWith("_log") || id.endsWith("_stem") || id.endsWith("_hyphae"))
                .filter(id -> profile.countItem(id) > 0)
                .max((left, right) -> Integer.compare(profile.countItem(left), profile.countItem(right)))
                .map(id -> {
                    String path = id.substring(id.indexOf(':') + 1);
                    String suffix = path.endsWith("_log") ? "_log"
                            : path.endsWith("_stem") ? "_stem" : "_hyphae";
                    return path.substring(0, path.length() - suffix.length());
                })
                .filter(style -> !style.isBlank())
                .orElse("oak");
    }

    private static Block block(String id, Block fallback) {
        try {
            Block result = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
            return result == Blocks.AIR ? fallback : result;
        } catch (RuntimeException exception) {
            return fallback;
        }
    }

    private static int footprintRadius(int tier) {
        return switch (tier) {
            case 1 -> 2;
            case 2 -> 3;
            case 3 -> 4;
            default -> 5;
        };
    }

    private static int wallHeight(int tier) {
        return switch (tier) {
            case 1, 2 -> 2;
            case 3 -> 3;
            default -> 4;
        };
    }

    private static int roofHeight(int tier) {
        return footprintRadius(tier) + 2;
    }

    private static int stoneWallLayers(int tier) {
        return tier >= 4 ? 2 : tier == 3 ? 1 : 0;
    }

    private static int clampWorld(int coordinate) {
        return Math.max(-488, Math.min(488, coordinate));
    }

    private static String tierName(int tier) {
        return switch (tier) {
            case 1 -> "a starter wooden hut";
            case 2 -> "an expanded timber cabin";
            case 3 -> "a stone cottage";
            case 4 -> "a premium manor";
            default -> "a shelter";
        };
    }
}
