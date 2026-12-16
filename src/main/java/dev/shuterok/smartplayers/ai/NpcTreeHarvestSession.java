package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A tree is one committed harvesting job, not a series of unrelated single-block
 * mining tasks. The natural log component is captured once, then its positions are
 * processed one at a time. The queue is stored in the NPC profile so a save/reload
 * does not silently abandon the rest of the tree.
 *
 * Only blocks in already-loaded chunks are inspected. The scan is bounded and will
 * never force a chunk load or include tracked player-placed logs.
 */
public final class NpcTreeHarvestSession {
    private static final int HORIZONTAL_RADIUS = 8;
    private static final int VERTICAL_HEIGHT = 32;
    private static final int MAX_TREE_LOGS = 1_024;
    private static final long MAX_STALE_WAIT_TICKS = 2_400L;

    private NpcTreeHarvestSession() {}

    public static boolean begin(ServerLevel level, SmartPlayerEntity npc,
                                NpcProfile profile, BlockPos root) {
        if (level == null || npc == null || profile == null || root == null) return false;
        if (profile.treeHarvestQueue == null) profile.treeHarvestQueue = new ArrayList<>();
        if (profile.treeHarvestActive && !profile.treeHarvestQueue.isEmpty()) return true;
        clear(profile);

        if (!LiveNpcBrain.isHarvestableTreeLog(level, npc, root)) return false;

        // Resource discovery may select a middle/upper trunk block. Normalize to the
        // bottom of the connected vertical trunk before scanning so the session never
        // leaves lower trunk courses behind just because the NPC approached from above.
        for (int depth = 0; depth < VERTICAL_HEIGHT; depth++) {
            BlockPos below = root.below();
            if (!level.hasChunkAt(below) || !level.getBlockState(below).is(BlockTags.LOGS)) break;
            root = below;
        }

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        String dimension = level.dimension().identifier().toString();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        Set<Long> visited = new HashSet<>();
        List<BlockPos> logs = new ArrayList<>();
        pending.add(root.immutable());
        visited.add(root.asLong());

        while (!pending.isEmpty() && logs.size() < MAX_TREE_LOGS) {
            BlockPos current = pending.removeFirst();
            if (!level.hasChunkAt(current)
                    || !level.getBlockState(current).is(BlockTags.LOGS)
                    || LiveNpcBrain.isProtectedTreeHarvestLog(level, npc, current)) continue;
            logs.add(current.immutable());

            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) continue;
                        BlockPos next = current.offset(dx, dy, dz);
                        if (Math.abs(next.getX() - root.getX()) > HORIZONTAL_RADIUS
                                || Math.abs(next.getZ() - root.getZ()) > HORIZONTAL_RADIUS
                                || next.getY() < root.getY()
                                || next.getY() > root.getY() + VERTICAL_HEIGHT
                                || !level.hasChunkAt(next)
                                || visited.contains(next.asLong())) continue;
                        if (!level.getBlockState(next).is(BlockTags.LOGS)
                                || LiveNpcBrain.isProtectedTreeHarvestLog(level, npc, next)) continue;
                        visited.add(next.asLong());
                        pending.addLast(next.immutable());
                    }
                }
            }
        }

        if (logs.isEmpty()) return false;
        // Fell from the crown down. The block-work navigation may stand on top of
        // the current log; removing upper logs first lets the NPC drop onto the still
        // intact lower trunk instead of deleting its own support and falling through
        // an already-cleared column.
        logs.sort(Comparator.comparingInt((BlockPos pos) -> pos.getY()).reversed()
                .thenComparingDouble((BlockPos pos) -> pos.distToCenterSqr(
                        root.getX() + 0.5D, root.getY() + 0.5D, root.getZ() + 0.5D))
                .thenComparingInt((BlockPos pos) -> pos.getX())
                .thenComparingInt((BlockPos pos) -> pos.getZ()));

        profile.treeHarvestRootX = root.getX();
        profile.treeHarvestRootY = root.getY();
        profile.treeHarvestRootZ = root.getZ();
        profile.treeHarvestDimensionId = level.dimension().identifier().toString();
        profile.treeHarvestLastProgressTick = level.getGameTime();
        profile.treeHarvestQueue = new ArrayList<>(logs.size());
        for (BlockPos log : logs) profile.treeHarvestQueue.add(log.asLong());
        profile.treeHarvestActive = true;
        return true;
    }

    /** Drop a saved queue if the NPC has travelled to a different dimension. */
    public static void ensureDimension(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.treeHarvestActive) return;
        String current = level.dimension().identifier().toString();
        String owner = profile.treeHarvestDimensionId == null ? "" : profile.treeHarvestDimensionId;
        if (!owner.isBlank() && !owner.equals(current)) clear(profile);
        else if (owner.isBlank()) profile.treeHarvestDimensionId = current;
    }

    /** Returns the next still-existing log. Empty unloaded space is never generated. */
    public static BlockPos peek(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.treeHarvestActive) return null;
        ensureDimension(level, profile);
        if (!profile.treeHarvestActive) return null;
        if (profile.treeHarvestQueue == null) profile.treeHarvestQueue = new ArrayList<>();
        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        String dimension = level.dimension().identifier().toString();

        while (!profile.treeHarvestQueue.isEmpty()) {
            BlockPos next = BlockPos.of(profile.treeHarvestQueue.getFirst());
            if (!level.hasChunkAt(next)) {
                if (level.getGameTime() >= profile.treeHarvestLastProgressTick
                        && level.getGameTime() - profile.treeHarvestLastProgressTick > MAX_STALE_WAIT_TICKS) {
                    clear(profile);
                }
                return null;
            }
            if (level.getBlockState(next).is(BlockTags.LOGS)
                    && !data.isPlayerPlacedBlock(dimension, next)) return next;
            profile.treeHarvestQueue.removeFirst();
            profile.treeHarvestLastProgressTick = level.getGameTime();
        }
        clear(profile);
        return null;
    }

    public static boolean isCurrent(NpcProfile profile, BlockPos target) {
        return profile != null && target != null && profile.treeHarvestActive
                && profile.treeHarvestQueue != null && !profile.treeHarvestQueue.isEmpty()
                && profile.treeHarvestQueue.getFirst() == target.asLong();
    }

    /** Remove a harvested or unreachable queue entry and expose the next candidate. */
    public static BlockPos advance(ServerLevel level, NpcProfile profile, BlockPos finished) {
        if (profile == null || !profile.treeHarvestActive || profile.treeHarvestQueue == null) return null;
        if (finished != null) {
            long key = finished.asLong();
            profile.treeHarvestLastProgressTick = level == null
                    ? profile.treeHarvestLastProgressTick : level.getGameTime();
            if (!profile.treeHarvestQueue.isEmpty() && profile.treeHarvestQueue.getFirst() == key) {
                profile.treeHarvestQueue.removeFirst();
            } else {
                profile.treeHarvestQueue.remove(Long.valueOf(key));
            }
        }
        return peek(level, profile);
    }

    public static int remaining(NpcProfile profile) {
        return profile == null || profile.treeHarvestQueue == null
                ? 0 : profile.treeHarvestQueue.size();
    }

    public static void clear(NpcProfile profile) {
        if (profile == null) return;
        profile.treeHarvestActive = false;
        profile.treeHarvestRootX = 0;
        profile.treeHarvestRootY = 0;
        profile.treeHarvestRootZ = 0;
        profile.treeHarvestDimensionId = "";
        profile.treeHarvestLastProgressTick = 0L;
        if (profile.treeHarvestQueue == null) profile.treeHarvestQueue = new ArrayList<>();
        else profile.treeHarvestQueue.clear();
    }
}
