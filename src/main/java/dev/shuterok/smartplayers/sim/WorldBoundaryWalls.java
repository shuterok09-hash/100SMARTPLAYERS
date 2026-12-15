package dev.shuterok.smartplayers.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

/**
 * Builds continuous, full-height bedrock walls at the four sides of the 2000 x 2000
 * survival area. Chunks are never force-loaded: a wall section is built when its
 * boundary chunk is naturally loaded. The vanilla world border is the immediate,
 * invisible hard stop while the physical bedrock section is being generated.
 */
public final class WorldBoundaryWalls {
    public static final int WORLD_SIZE = 2000;
    public static final int NETHER_WORLD_SIZE = NpcDimensionPolicy.NETHER_RETURN_RADIUS * 2 + 2;
    public static final double VANILLA_END_WORLD_BORDER_SIZE = 59_999_968.0D;
    public static final int MIN_WALL_BLOCK = -1000;
    public static final int MAX_WALL_BLOCK = 999;
    public static final int MIN_TRAVEL_BLOCK = -999;
    public static final int MAX_TRAVEL_BLOCK = 998;
    public static final int MIN_WALL_CHUNK = Math.floorDiv(MIN_WALL_BLOCK, 16); // -63
    public static final int MAX_WALL_CHUNK = Math.floorDiv(MAX_WALL_BLOCK, 16); // 62

    // Previous releases incorrectly used a 500-block radius. Remove those inner walls as
    // their chunks load so existing saves expand into the new 1000-block radius.
    private static final int LEGACY_MIN_WALL_BLOCK = -500;
    private static final int LEGACY_MAX_WALL_BLOCK = 499;
    private static final int LEGACY_MIN_WALL_CHUNK = Math.floorDiv(LEGACY_MIN_WALL_BLOCK, 16);
    private static final int LEGACY_MAX_WALL_CHUNK = Math.floorDiv(LEGACY_MAX_WALL_BLOCK, 16);

    private static final int WALL_HEIGHT_PER_TICK = 16;
    private static final int MAX_WALL_JOBS_PER_TICK = 4;
    private static final Queue<BoundaryWallJob> PENDING = new ArrayDeque<>();
    private static final Set<String> SCHEDULED = new HashSet<>();

    private static final class BoundaryWallJob {
        private final ServerLevel level;
        private final ChunkPos chunkPos;
        private final boolean xEdge;
        private final boolean zEdge;
        private int nextY;

        private BoundaryWallJob(ServerLevel level, ChunkPos chunkPos, boolean xEdge, boolean zEdge) {
            this.level = level;
            this.chunkPos = chunkPos;
            this.xEdge = xEdge;
            this.zEdge = zEdge;
            this.nextY = level.getMinY();
        }

        private String key() {
            return level.dimension().identifier() + "|" + chunkPos.x() + "|" + chunkPos.z();
        }
    }

    private WorldBoundaryWalls() {}

    /**
     * The Overworld keeps the exact 2000x2000 map. The Nether is bounded to the
     * coordinate envelope required for safe 8:1 portal return. The End receives
     * only its ordinary vanilla border size; physical map walls are Overworld-only.
     */
    public static double worldBorderSizeForDimension(String dimensionId) {
        if (NpcDimensionPolicy.OVERWORLD.equals(dimensionId)) return WORLD_SIZE;
        if (NpcDimensionPolicy.NETHER.equals(dimensionId)) return NETHER_WORLD_SIZE;
        if ("minecraft:the_end".equals(dimensionId)) return VANILLA_END_WORLD_BORDER_SIZE;
        return Double.NaN;
    }

    public static boolean buildsPhysicalBoundaryWalls(String dimensionId) {
        return NpcDimensionPolicy.OVERWORLD.equals(dimensionId);
    }

    public static void configureWorldBorders(Iterable<ServerLevel> dimensions) {
        for (ServerLevel level : dimensions) {
            String dimensionId = level.dimension().identifier().toString();
            double borderSize = worldBorderSizeForDimension(dimensionId);
            if (Double.isNaN(borderSize)) continue;
            level.getWorldBorder().setCenter(0.0D, 0.0D);
            level.getWorldBorder().setSize(borderSize);
        }
    }

    /** Only Overworld perimeter chunks receive physical bedrock wall work. */
    public static void onChunkLoad(ServerLevel level, ChunkPos chunkPos) {
        if (level == null || chunkPos == null) return;
        if (isOverworld(level)) {
            clearLegacyInnerWalls(level, chunkPos);
            scheduleBoundaryChunk(level, chunkPos);
        } else if (isEnd(level)) {
            // Previous releases applied full-height mod walls to every dimension.
            // Remove those saved End walls as the affected chunks naturally load.
            clearLegacyInnerWalls(level, chunkPos);
            clearCurrentBoundaryWalls(level, chunkPos);
        }
    }

    private static boolean isOverworld(ServerLevel level) {
        return level != null && buildsPhysicalBoundaryWalls(
                level.dimension().identifier().toString());
    }

    private static boolean isEnd(ServerLevel level) {
        return level != null && "minecraft:the_end".equals(
                level.dimension().identifier().toString());
    }

    /** Existing mod walls may be cleaned in the End, but may never be built there. */
    public static boolean cleansHistoricalBoundaryWalls(String dimensionId) {
        return NpcDimensionPolicy.OVERWORLD.equals(dimensionId)
                || "minecraft:the_end".equals(dimensionId);
    }

    /**
     * Delete bedrock walls generated by the old 500-block-radius release. The old
     * boundary was a full-height replacement, so reconstruct each column from natural
     * terrain on either side rather than leaving a vertical void through hills.
     */
    public static void clearLegacyInnerWalls(ServerLevel level, ChunkPos chunkPos) {
        if (level == null || !cleansHistoricalBoundaryWalls(
                level.dimension().identifier().toString()) || chunkPos == null) return;
        boolean oldXEdge = chunkPos.x() == LEGACY_MIN_WALL_CHUNK
                || chunkPos.x() == LEGACY_MAX_WALL_CHUNK;
        boolean oldZEdge = chunkPos.z() == LEGACY_MIN_WALL_CHUNK
                || chunkPos.z() == LEGACY_MAX_WALL_CHUNK;
        if (!oldXEdge && !oldZEdge) return;

        // Preserve the Overworld's five natural floor-bedrock layers. The End has no
        // bedrock floor, so remove old full-height mod walls from its minY upward.
        int startY = isEnd(level) ? level.getMinY() : level.getMinY() + 5;
        int maxY = level.getMaxY();
        if (oldXEdge) {
            int wallX = chunkPos.x() == LEGACY_MIN_WALL_CHUNK
                    ? LEGACY_MIN_WALL_BLOCK : LEGACY_MAX_WALL_BLOCK;
            int minZ = Math.max(LEGACY_MIN_WALL_BLOCK, chunkPos.getMinBlockZ());
            int maxZ = Math.min(LEGACY_MAX_WALL_BLOCK, chunkPos.getMinBlockZ() + 15);
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = startY; y < maxY; y++) {
                    BlockPos wall = new BlockPos(wallX, y, z);
                    restoreLegacyBedrock(level, wall, wall.west(), wall.east());
                }
            }
        }
        if (oldZEdge) {
            int wallZ = chunkPos.z() == LEGACY_MIN_WALL_CHUNK
                    ? LEGACY_MIN_WALL_BLOCK : LEGACY_MAX_WALL_BLOCK;
            int minX = Math.max(LEGACY_MIN_WALL_BLOCK, chunkPos.getMinBlockX());
            int maxX = Math.min(LEGACY_MAX_WALL_BLOCK, chunkPos.getMinBlockX() + 15);
            for (int x = minX; x <= maxX; x++) {
                for (int y = startY; y < maxY; y++) {
                    BlockPos wall = new BlockPos(x, y, wallZ);
                    restoreLegacyBedrock(level, wall, wall.north(), wall.south());
                }
            }
        }
    }

    /**
     * Remove the current 2000x2000 mod wall coordinates from old End saves.
     * This only touches perimeter columns in the naturally loaded chunk.
     */
    public static void clearCurrentBoundaryWalls(ServerLevel level, ChunkPos chunkPos) {
        if (!isEnd(level) || chunkPos == null) return;
        boolean xEdge = chunkPos.x() == MIN_WALL_CHUNK || chunkPos.x() == MAX_WALL_CHUNK;
        boolean zEdge = chunkPos.z() == MIN_WALL_CHUNK || chunkPos.z() == MAX_WALL_CHUNK;
        if (!xEdge && !zEdge) return;

        if (xEdge) {
            int wallX = chunkPos.x() == MIN_WALL_CHUNK ? MIN_WALL_BLOCK : MAX_WALL_BLOCK;
            int minZ = Math.max(MIN_WALL_BLOCK, chunkPos.getMinBlockZ());
            int maxZ = Math.min(MAX_WALL_BLOCK, chunkPos.getMinBlockZ() + 15);
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = level.getMinY(); y < level.getMaxY(); y++) {
                    BlockPos wall = new BlockPos(wallX, y, z);
                    restoreLegacyBedrock(level, wall, wall.west(), wall.east());
                }
            }
        }
        if (zEdge) {
            int wallZ = chunkPos.z() == MIN_WALL_CHUNK ? MIN_WALL_BLOCK : MAX_WALL_BLOCK;
            int minX = Math.max(MIN_WALL_BLOCK, chunkPos.getMinBlockX());
            int maxX = Math.min(MAX_WALL_BLOCK, chunkPos.getMinBlockX() + 15);
            for (int x = minX; x <= maxX; x++) {
                for (int y = level.getMinY(); y < level.getMaxY(); y++) {
                    BlockPos wall = new BlockPos(x, y, wallZ);
                    restoreLegacyBedrock(level, wall, wall.north(), wall.south());
                }
            }
        }
    }

    private static void restoreLegacyBedrock(ServerLevel level, BlockPos wall,
                                             BlockPos firstNeighbor, BlockPos secondNeighbor) {
        if (!level.getBlockState(wall).is(Blocks.BEDROCK)) return;
        BlockState first = level.getBlockState(firstNeighbor);
        BlockState second = level.getBlockState(secondNeighbor);
        boolean firstNatural = isRestorableNaturalBlock(first);
        boolean secondNatural = isRestorableNaturalBlock(second);

        BlockState replacement = Blocks.AIR.defaultBlockState();
        if (firstNatural && secondNatural) {
            // Preserve fluids when removing an old wall through a river or lake.
            replacement = !first.getFluidState().isEmpty() ? first : second;
        } else if (firstNatural) {
            replacement = first;
        } else if (secondNatural) {
            replacement = second;
        }
        level.setBlock(wall, replacement, 2);
    }

    private static boolean isRestorableNaturalBlock(BlockState state) {
        return state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)
                || state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK)
                || state.is(Blocks.COARSE_DIRT) || state.is(Blocks.ROOTED_DIRT)
                || state.is(Blocks.MUD) || state.is(Blocks.PODZOL)
                || state.is(Blocks.MYCELIUM) || state.is(Blocks.GRAVEL)
                || state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)
                || state.is(Blocks.CLAY) || state.is(Blocks.WATER)
                || state.is(Blocks.LAVA) || state.is(Blocks.ICE)
                || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)
                || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.MOSS_BLOCK)
                || state.is(Blocks.END_STONE);
    }

    /** Public to let GameTests exercise the exact production wall queue. */
    public static void scheduleBoundaryChunk(ServerLevel level, ChunkPos chunkPos) {
        if (!isOverworld(level) || chunkPos == null) return;
        boolean xEdge = chunkPos.x() == MIN_WALL_CHUNK || chunkPos.x() == MAX_WALL_CHUNK;
        boolean zEdge = chunkPos.z() == MIN_WALL_CHUNK || chunkPos.z() == MAX_WALL_CHUNK;
        if (!xEdge && !zEdge) return;

        BoundaryWallJob job = new BoundaryWallJob(level, chunkPos, xEdge, zEdge);
        if (SCHEDULED.add(job.key())) PENDING.add(job);
    }

    /** Called once per server tick. A chunk's full-height wall is placed in small slices. */
    public static void tick() {
        int jobs = Math.min(MAX_WALL_JOBS_PER_TICK, PENDING.size());
        for (int i = 0; i < jobs; i++) {
            BoundaryWallJob job = PENDING.poll();
            if (job == null) break;

            ServerLevel level = job.level;
            if (!isOverworld(level)) {
                SCHEDULED.remove(job.key());
                continue;
            }
            int minY = level.getMinY();
            int maxY = level.getMaxY();
            BlockPos loadedProbe = new BlockPos(job.chunkPos.getMinBlockX(), minY,
                    job.chunkPos.getMinBlockZ());
            if (!level.hasChunkAt(loadedProbe)) {
                SCHEDULED.remove(job.key());
                continue;
            }

            int endY = Math.min(maxY, job.nextY + WALL_HEIGHT_PER_TICK);
            placeWallSlice(level, job.chunkPos, job.xEdge, job.zEdge, job.nextY, endY);

            job.nextY = endY;
            if (job.nextY < maxY) PENDING.add(job);
            else SCHEDULED.remove(job.key());
        }
    }

    /**
     * GameTest helper that uses the same block placement routine as the live queue,
     * but completes one already-loaded perimeter chunk synchronously.
     */
    public static void buildBoundaryChunkNowForTesting(ServerLevel level, ChunkPos chunkPos) {
        if (!isOverworld(level) || chunkPos == null) return;
        boolean xEdge = chunkPos.x() == MIN_WALL_CHUNK || chunkPos.x() == MAX_WALL_CHUNK;
        boolean zEdge = chunkPos.z() == MIN_WALL_CHUNK || chunkPos.z() == MAX_WALL_CHUNK;
        if (!xEdge && !zEdge) return;
        BlockPos probe = new BlockPos(chunkPos.getMinBlockX(), level.getMinY(), chunkPos.getMinBlockZ());
        if (!level.hasChunkAt(probe)) return;
        placeWallSlice(level, chunkPos, xEdge, zEdge, level.getMinY(), level.getMaxY());
    }

    private static void placeWallSlice(ServerLevel level, ChunkPos chunkPos,
                                       boolean xEdge, boolean zEdge, int startY, int endY) {
        for (int y = startY; y < endY; y++) {
            if (xEdge) {
                int wallX = chunkPos.x() == MIN_WALL_CHUNK ? MIN_WALL_BLOCK : MAX_WALL_BLOCK;
                int minZ = Math.max(MIN_WALL_BLOCK, chunkPos.getMinBlockZ());
                int maxZ = Math.min(MAX_WALL_BLOCK, chunkPos.getMinBlockZ() + 15);
                for (int z = minZ; z <= maxZ; z++) {
                    placeBedrock(level, new BlockPos(wallX, y, z));
                }
            }
            if (zEdge) {
                int wallZ = chunkPos.z() == MIN_WALL_CHUNK ? MIN_WALL_BLOCK : MAX_WALL_BLOCK;
                int minX = Math.max(MIN_WALL_BLOCK, chunkPos.getMinBlockX());
                int maxX = Math.min(MAX_WALL_BLOCK, chunkPos.getMinBlockX() + 15);
                for (int x = minX; x <= maxX; x++) {
                    placeBedrock(level, new BlockPos(x, y, wallZ));
                }
            }
        }
    }

    public static boolean hasPendingJobs() {
        return !PENDING.isEmpty();
    }

    private static void placeBedrock(ServerLevel level, BlockPos position) {
        if (!level.getBlockState(position).is(Blocks.BEDROCK)) {
            level.setBlock(position, Blocks.BEDROCK.defaultBlockState(), 2);
        }
    }
}
