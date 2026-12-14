package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.Map;

/** Stores physical loot when possible and drops any overflow into the world. */
public final class NpcLootCollection {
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
            ItemEntity drop = new ItemEntity(level,
                    position.getX() + 0.5D, position.getY() + 0.5D, position.getZ() + 0.5D,
                    new ItemStack(item, count));
            level.addFreshEntity(drop);
            remaining -= count;
        }
        return stored;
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
