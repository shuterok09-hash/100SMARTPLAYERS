package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Map;

/** Stores physical loot when possible and drops any overflow into the world. */
public final class NpcLootCollection {
    private static final String PENDING_DROP_PREFIX = "pending_world_drop:";

    private NpcLootCollection() {
    }

    public static int collectOrDrop(ServerLevel level, BlockPos position, NpcProfile profile,
                                    String itemId, int amount) {
        if (level == null || position == null || profile == null
                || itemId == null || itemId.isBlank() || amount <= 0) return 0;

        int before = profile.countItem(itemId);
        profile.addItem(itemId, amount);
        int stored = Math.max(0, profile.countItem(itemId) - before);
        int remaining = amount - stored;
        if (remaining <= 0) return stored;

        Item item;
        try {
            item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
        } catch (RuntimeException exception) {
            return stored;
        }
        if (item == net.minecraft.world.item.Items.AIR) return stored;

        int stackLimit = Math.max(1, new ItemStack(item).getMaxStackSize());
        while (remaining > 0) {
            int count = Math.min(stackLimit, remaining);
            ItemStack overflow = new ItemStack(item, count);
            if (!spawnOverflowStack(level, position, overflow)) {
                // Preserve world-loot overflow separately from death drops. The queue is
                // retried only when this NPC's current chunk is already naturally loaded.
                queuePendingDrop(profile, itemId, count);
                profile.lastAction = "queued " + count + " overflow " + itemId
                        + " until a safe world drop position is available";
            } else {
                profile.lastAction = "dropped " + count + " overflow " + itemId + " into the world";
            }
            remaining -= count;
        }
        return stored;
    }

    private static void queuePendingDrop(NpcProfile profile, String itemId, int amount) {
        if (profile == null || itemId == null || itemId.isBlank() || amount <= 0) return;
        if (profile.structureSites == null) profile.structureSites = new java.util.LinkedHashMap<>();
        String key = PENDING_DROP_PREFIX + itemId;
        int previous;
        try {
            previous = Integer.parseInt(profile.structureSites.getOrDefault(key, "0"));
        } catch (NumberFormatException ignored) {
            previous = 0;
        }
        profile.structureSites.put(key, Integer.toString(
                (int) Math.min(Integer.MAX_VALUE, (long) previous + amount)));
    }

    /**
     * Retries physical overflow drops only inside an already loaded chunk.
     * It never creates a chunk ticket or converts the queue into inventory items.
     */
    public static int materializePendingDrops(ServerLevel level, BlockPos position,
                                              NpcProfile profile,
                                              dev.shuterok.smartplayers.data.SmartPlayersSavedData data) {
        if (level == null || position == null || profile == null
                || profile.structureSites == null || !level.hasChunkAt(position)) return 0;
        int materialized = 0;
        for (String key : java.util.List.copyOf(profile.structureSites.keySet())) {
            if (key == null || !key.startsWith(PENDING_DROP_PREFIX)) continue;
            String itemId = key.substring(PENDING_DROP_PREFIX.length());
            int remaining;
            try {
                remaining = Math.max(0, Integer.parseInt(profile.structureSites.getOrDefault(key, "0")));
            } catch (NumberFormatException ignored) {
                profile.structureSites.remove(key);
                continue;
            }
            if (remaining <= 0) {
                profile.structureSites.remove(key);
                continue;
            }
            Item item;
            try {
                item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
            } catch (RuntimeException exception) {
                continue;
            }
            if (item == Items.AIR) continue;
            int stackLimit = Math.max(1, new ItemStack(item).getMaxStackSize());
            while (remaining > 0) {
                int count = Math.min(stackLimit, remaining);
                if (!spawnOverflowStack(level, position, new ItemStack(item, count))) break;
                remaining -= count;
                materialized += count;
            }
            if (remaining <= 0) profile.structureSites.remove(key);
            else profile.structureSites.put(key, Integer.toString(remaining));
        }
        if (materialized > 0) {
            profile.lastAction = "materialized " + materialized + " previously queued world-loot items";
            if (data != null) data.changed();
        }
        return materialized;
    }

    private static boolean spawnOverflowStack(ServerLevel level, BlockPos position, ItemStack stack) {
        if (level == null || position == null || stack == null || stack.isEmpty()) return false;
        // Try the block center first (the normal drop point), then a few nearby sub-block
        // offsets. All candidates remain in the naturally loaded chunk and within the
        // originating block's footprint, so no chunk ticket or terrain mutation is needed.
        double[][] offsets = {
                {0.50D, 0.50D, 0.50D},
                {0.35D, 0.65D, 0.50D},
                {0.65D, 0.65D, 0.50D},
                {0.50D, 0.75D, 0.35D},
                {0.50D, 0.75D, 0.65D}
        };
        for (double[] offset : offsets) {
            double x = position.getX() + offset[0];
            double y = position.getY() + offset[1];
            double z = position.getZ() + offset[2];
            BlockPos candidate = BlockPos.containing(x, y, z);
            if (!level.hasChunkAt(candidate)
                    || !level.getWorldBorder().isWithinBounds(candidate)) continue;
            ItemEntity drop = new ItemEntity(level, x, y, z, stack.copy());
            drop.setDefaultPickUpDelay();
            if (level.addFreshEntity(drop)) return true;
        }
        return false;
    }

    public static int collectOrDrop(ServerLevel level, BlockPos position, NpcProfile profile,
                                    Map<String, Integer> drops) {
        if (drops == null || drops.isEmpty()) return 0;
        int stored = 0;
        for (Map.Entry<String, Integer> entry : drops.entrySet()) {
            stored += collectOrDrop(level, position, profile, entry.getKey(),
                    entry.getValue() == null ? 0 : entry.getValue());
        }
        return stored;
    }
}
