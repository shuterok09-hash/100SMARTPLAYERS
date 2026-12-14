package dev.shuterok.smartplayers.data;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.world.item.ItemStack;

/** A component-preserving inventory stack encoded with the same vanilla codec as auction listings. */
public final class NpcStoredStack {
    public String itemId = "";
    public int count;
    /** Encoded single-item ItemStack (count is stored separately so stacks can be merged safely). */
    public String stackData = "";

    public NpcStoredStack() {
    }

    public NpcStoredStack(String itemId, int count, String stackData) {
        this.itemId = itemId == null ? "" : itemId;
        this.count = Math.max(0, count);
        this.stackData = stackData == null ? "" : stackData;
    }

    public static String encodeSingle(ItemStack source) {
        if (source == null || source.isEmpty()) return "";
        ItemStack single = source.copy();
        single.setCount(1);
        try {
            return ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, single).getOrThrow().toString();
        } catch (RuntimeException exception) {
            return "";
        }
    }

    public boolean isValid() {
        return itemId != null && !itemId.isBlank() && count > 0
                && stackData != null && !stackData.isBlank();
    }

    public NpcStoredStack copy() {
        return new NpcStoredStack(itemId, count, stackData);
    }

    public ItemStack toItemStack() {
        if (!isValid()) return ItemStack.EMPTY;
        try {
            ItemStack stack = ItemStack.CODEC.parse(JsonOps.INSTANCE,
                    JsonParser.parseString(stackData)).getOrThrow();
            if (stack.isEmpty() || !itemId.equals(net.minecraft.core.registries.BuiltInRegistries.ITEM
                    .getKey(stack.getItem()).toString())) return ItemStack.EMPTY;
            stack.setCount(Math.min(Math.max(1, stack.getMaxStackSize()), count));
            return stack;
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }
}
