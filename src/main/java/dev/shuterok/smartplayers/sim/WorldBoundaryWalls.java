package dev.shuterok.smartplayers.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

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
    public static final int MIN_WALL_BLOCK = -1000;
    public static final int MAX_WALL_BLOCK = 999;
    public static final int MIN_TRAVEL_BLOCK = -999;
    public static final int MAX_TRAVEL_BLOCK = 998;
    public static final int MIN_WALL_CHUNK = Math.floorDiv(MIN_WALL_BLOCK, 16); // -63
    public static final int MAX_WALL_CHUNK = Math.floorDiv(MAX_WALL_BLOCK, 16); // 62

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

    /** Apply the same centered 2000 x 2000 hard border in every server dimension. */
    public static void configureWorldBorders(Iterable<ServerLevel> dimensions) {
        for (ServerLevel level : dimensions) {
            level.getWorldBorder().setCenter(0.0D, 0.0D);
            level.getWorldBorder().setSize(WORLD_SIZE);
        }
    }

    /** Called by ChunkEvent.Load; only the four perimeter chunk strips enqueue work. */
    public static void onChunkLoad(ServerLevel level, ChunkPos chunkPos) {
        scheduleBoundaryChunk(level, chunkPos);
    }

    /** Public to let GameTests exercise the exact production wall queue. */
    public static void scheduleBoundaryChunk(ServerLevel level, ChunkPos chunkPos) {
        if (level == null || chunkPos == null) return;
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
        if (level == null || chunkPos == null) return;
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
