package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.tags.BlockTags;

import java.util.List;

/**
 * Durable construction work queue shared by homes and settlement facilities.
 * Each server tick clears a few natural obstacles or places a few blueprint blocks.
 * The current phase and cursor live in NpcProfile, so restarts cannot finish a house instantly.
 */
public final class NpcConstructionManager {
    public static final String HOUSE = "house";
    public static final String FACILITY = "facility";
    private static final int CLEAR_PER_TICK = 5;
    private static final int BUILD_PER_TICK = 1;

    private NpcConstructionManager() {}

    public static boolean active(NpcProfile profile) {
        return profile != null && profile.constructionType != null
                && !profile.constructionType.isBlank();
    }

    public static boolean isHouse(NpcProfile profile) {
        return active(profile) && HOUSE.equals(profile.constructionType);
    }

    public static boolean isFacility(NpcProfile profile) {
        return active(profile) && FACILITY.equals(profile.constructionType);
    }

    public static void begin(NpcProfile profile, String type, String id, BlockPos site,
                             int tier, String woodStyle, String stoneStyle, boolean useGlass) {
        if (profile == null || site == null || active(profile)) return;
        profile.constructionType = type;
        profile.constructionId = id;
        profile.constructionX = site.getX();
        profile.constructionY = site.getY();
        profile.constructionZ = site.getZ();
        profile.constructionTier = tier;
        profile.constructionWoodStyle = woodStyle == null ? "oak" : woodStyle;
        profile.constructionStoneStyle = stoneStyle == null ? "cobblestone" : stoneStyle;
        profile.constructionArchitecture = profile.homeArchitecture == null
                || profile.homeArchitecture.isBlank()
                ? (profile.homeBuilt ? "temperate_cottage"
                    : NpcHouseArchitecture.forBiome(profile.biomeId).id())
                : profile.homeArchitecture;
        profile.homeArchitecture = profile.constructionArchitecture;
        profile.constructionUseGlass = useGlass;
        profile.constructionPhase = "clearing";
        profile.constructionProgress = 0;
        profile.constructionClearingProgress = 0;
    }

    public static BlockPos site(NpcProfile profile) {
        if (!active(profile)) return null;
        return new BlockPos(profile.constructionX, profile.constructionY, profile.constructionZ);
    }

    public static BlockPos workPosition(NpcProfile profile) {
        BlockPos site = site(profile);
        if (site == null) return null;
        int radius = footprintRadius(profile);
        return site.offset(0, 1, radius + 2);
    }

    public static int progress(NpcProfile profile) {
        return profile == null ? 0 : Math.max(0, profile.constructionProgress);
    }

    public static String phase(NpcProfile profile) {
        return profile == null || profile.constructionPhase == null ? "" : profile.constructionPhase;
    }

    public static int plannedBlockCount(NpcProfile profile) {
        if (!active(profile)) return 0;
        return plan(profile).size();
    }

    /**
     * Advances one real construction slice. Returns true only after the final blueprint
     * block has been placed. A false result means that the job remains active.
     */
    public static boolean advance(ServerLevel level, NpcProfile profile) {
        if (level == null || !active(profile)) return false;
        BlockPos base = site(profile);
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        int radius = footprintRadius(profile);
        int height = clearanceHeight(profile);
        // Gable eaves and larger porches extend one block beyond the wall footprint.
        int extent = radius + 1;

        for (int dx = -extent; dx <= extent; dx++) {
            for (int dz = -extent; dz <= extent; dz++) {
                if (!level.hasChunkAt(base.offset(dx, 0, dz))) return false;
            }
        }

        if ("clearing".equals(profile.constructionPhase)) {
            int removed = 0;
            // Cut low trunk layers before foliage, so tree trunks remain identifiable.
            for (int dy = 1; dy <= height && removed < CLEAR_PER_TICK; dy++) {
                for (int dx = -extent; dx <= extent && removed < CLEAR_PER_TICK; dx++) {
                    for (int dz = -extent; dz <= extent && removed < CLEAR_PER_TICK; dz++) {
                        BlockPos pos = base.offset(dx, dy, dz);
                        if (!level.hasChunkAt(pos)) return false;
                        BlockState state = level.getBlockState(pos);
                        if (state.isAir()) continue;
                        if (!isNaturalClearable(level, data, pos, state)) {
                            profile.lastAction = "construction site blocked; preserving existing blocks";
                            return false;
                        }
                        // Cleared natural materials drop and remain available for NPC pickup.
                        level.destroyBlock(pos, true);
                        removed++;
                    }
                }
            }
            if (removed > 0) {
                profile.constructionClearingProgress += removed;
                profile.lastAction = "clearing natural obstacles for " + constructionName(profile);
                data.changed();
                return false;
            }
            profile.constructionPhase = "building";
            profile.constructionProgress = 0;
            profile.constructionClearingProgress = 0;
            profile.lastAction = "started block-by-block construction of " + constructionName(profile);
            data.changed();
            return false;
        }

        if (!"building".equals(profile.constructionPhase)) return false;
        List<NpcConstructionPlan.Placement> plan = plan(profile);
        int end = Math.min(plan.size(), profile.constructionProgress + BUILD_PER_TICK);
        for (int index = profile.constructionProgress; index < end; index++) {
            NpcConstructionPlan.Placement placement = plan.get(index);
            BlockPos pos = placement.position();
            if (!level.hasChunkAt(pos)) return false;
            if (data.isPlayerPlacedBlock(level.dimension().identifier().toString(), pos)) {
                profile.lastAction = "construction paused to protect a player-placed block";
                return false;
            }
            BlockState existing = level.getBlockState(pos);
            if (!existing.isAir()) {
                boolean naturalFoundation = pos.getY() == base.getY()
                        && isNaturalFoundation(existing)
                        && !data.isPlayerPlacedBlock(level.dimension().identifier().toString(), pos);
                if (!naturalFoundation) {
                    // A player or another system occupied this block after site selection.
                    profile.lastAction = "construction paused to preserve an occupied block";
                    return false;
                }
            }
            level.setBlock(pos, placement.state(), 3);
            profile.constructionProgress = index + 1;
        }
        data.changed();
        if (profile.constructionProgress >= plan.size()) {
            profile.lastAction = "completed block-by-block construction of " + constructionName(profile);
            return true;
        }
        return false;
    }

    public static void clear(NpcProfile profile) {
        if (profile == null) return;
        profile.constructionType = "";
        profile.constructionId = "";
        profile.constructionX = 0;
        profile.constructionY = 0;
        profile.constructionZ = 0;
        profile.constructionTier = 0;
        profile.constructionWoodStyle = "";
        profile.constructionStoneStyle = "";
        profile.constructionArchitecture = "";
        profile.constructionUseGlass = false;
        profile.constructionPhase = "";
        profile.constructionProgress = 0;
    }

    /** Vegetation/tree cover is skipped when locating the ground surface; terrain is not. */
    public static boolean isNaturalOvergrowth(ServerLevel level, BlockPos pos, BlockState state) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        if (state.isAir() || data.isPlayerPlacedBlock(level.dimension().identifier().toString(), pos)) return false;
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.FLOWERS) || state.is(BlockTags.SAPLINGS)
                || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN) || state.is(Blocks.LARGE_FERN)
                || state.is(Blocks.DEAD_BUSH) || state.is(Blocks.VINE)
                || state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.BROWN_MUSHROOM) || state.is(Blocks.RED_MUSHROOM)
                || state.is(Blocks.GLOW_LICHEN)) return true;
        return state.is(BlockTags.LOGS) && hasNaturalCanopy(level, data, pos);
    }

    /** Site search may remove leaves, grass and actual tree trunks, never a tracked player build. */
    public static boolean canClearNaturalBlock(ServerLevel level, BlockPos pos, BlockState state) {
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        return isNaturalClearable(level, data, pos, state);
    }

    private static boolean isNaturalFoundation(BlockState state) {
        return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SAND)
                || state.is(Blocks.RED_SAND) || state.is(Blocks.CLAY);
    }

    private static boolean isNaturalClearable(ServerLevel level, SmartPlayersSavedData data,
                                              BlockPos pos, BlockState state) {
        if (state.isAir() || data.isPlayerPlacedBlock(
                level.dimension().identifier().toString(), pos)) return false;
        if (state.is(BlockTags.LEAVES) || state.is(BlockTags.FLOWERS)
                || state.is(BlockTags.SAPLINGS)) return true;

        if (state.is(BlockTags.LOGS)) {
            return hasNaturalCanopy(level, data, pos);
        }

        // Natural surface terrain may be cut back to level a slope. Built blocks are not in this allow-list.
        if (state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.STONE) || state.is(Blocks.COBBLESTONE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.ANDESITE) || state.is(Blocks.TUFF)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SAND)
                || state.is(Blocks.RED_SAND) || state.is(Blocks.CLAY)) return true;

        return state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN) || state.is(Blocks.LARGE_FERN)
                || state.is(Blocks.DEAD_BUSH) || state.is(Blocks.VINE)
                || state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.BROWN_MUSHROOM) || state.is(Blocks.RED_MUSHROOM)
                || state.is(Blocks.GLOW_LICHEN);
    }

    private static boolean hasNaturalCanopy(ServerLevel level, SmartPlayersSavedData data, BlockPos log) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dy = 1; dy <= 7; dy++) {
                    BlockPos leaf = log.offset(dx, dy, dz);
                    if (!level.hasChunkAt(leaf)) continue;
                    if (level.getBlockState(leaf).is(BlockTags.LEAVES)
                            && !data.isPlayerPlacedBlock(level.dimension().identifier().toString(), leaf)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static List<NpcConstructionPlan.Placement> plan(NpcProfile profile) {
        if (isHouse(profile)) {
            return NpcConstructionPlan.house(site(profile), profile.constructionTier,
                    profile.constructionWoodStyle, profile.constructionStoneStyle,
                    profile.constructionUseGlass, profile.constructionArchitecture);
        }
        return NpcConstructionPlan.facility(site(profile), profile.constructionId,
                profile.constructionWoodStyle, profile.constructionStoneStyle,
                profile.constructionArchitecture);
    }

    private static int footprintRadius(NpcProfile profile) {
        if (isHouse(profile)) {
            return switch (profile.constructionTier) {
                case 1 -> 2;
                case 2 -> 3;
                case 3 -> 4;
                default -> 5;
            };
        }
        return "enchanting_hall".equals(profile.constructionId) ? 4 : 3;
    }

    private static int clearanceHeight(NpcProfile profile) {
        if (isHouse(profile)) {
            return switch (profile.constructionTier) {
                case 1 -> 7;
                case 2 -> 8;
                case 3 -> 10;
                default -> 12;
            };
        }
        return 9;
    }

    private static String constructionName(NpcProfile profile) {
        if (isHouse(profile)) return "house tier " + profile.constructionTier;
        return profile.constructionId == null ? "workplace" : profile.constructionId;
    }
}
