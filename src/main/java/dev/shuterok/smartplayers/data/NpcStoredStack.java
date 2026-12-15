package dev.shuterok.smartplayers.data;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryOps;
import net.minecraft.world.item.ItemStack;

/** A component-preserving inventory stack encoded with the same vanilla codec as auction listings. */
public final class NpcStoredStack {
    public String itemId = "";
    public int count;
    /** Max stack size captured from the active item registry. */
    public int maxStackSize = 1;
    /** Damage for legacy/recipe-created tools which have no extra component payload. */
    public int damage;
    /** Encoded single-item ItemStack (count is stored separately so stacks can be merged safely). */
    public String stackData = "";

    public NpcStoredStack() {
    }

    public NpcStoredStack(String itemId, int count, String stackData) {
        this(itemId, count, stackData, 0);
    }

    public NpcStoredStack(String itemId, int count, String stackData, int damage) {
        this.itemId = itemId == null ? "" : itemId;
        this.count = Math.max(0, count);
        this.stackData = stackData == null ? "" : stackData;
        this.damage = Math.max(0, damage);
        this.maxStackSize = NpcProfile.stackLimitForItemId(itemId);
    }

    public static String encodeSingle(ItemStack source) {
        return encodeSingle(source, null);
    }

    /** Encodes registry-backed components (including vanilla enchantments) with world registries. */
    public static String encodeSingle(ItemStack source, HolderLookup.Provider registries) {
        if (source == null || source.isEmpty()) return "";
        ItemStack single = source.copy();
        single.setCount(1);
        try {
            return registries == null
                    ? ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, single).getOrThrow().toString()
                    : ItemStack.CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries), single)
                            .getOrThrow().toString();
        } catch (RuntimeException exception) {
            return "";
        }
    }

    public boolean isValid() {
        return itemId != null && !itemId.isBlank() && count > 0 && stackData != null;
    }

    public NpcStoredStack copy() {
        NpcStoredStack copy = new NpcStoredStack(itemId, count, stackData, damage);
        copy.maxStackSize = Math.max(1, Math.min(64, maxStackSize));
        return copy;
    }

    public ItemStack toItemStack() {
        return toItemStack(null);
    }

    /** Decodes component references against the live world's dynamic registries when available. */
    public ItemStack toItemStack(HolderLookup.Provider registries) {
        if (!isValid()) return ItemStack.EMPTY;
        try {
            ItemStack stack;
            if (stackData.isBlank()) {
                var item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
                if (item == net.minecraft.world.item.Items.AIR) return ItemStack.EMPTY;
                stack = new ItemStack(item);
                if (stack.getMaxDamage() > 0) {
                    stack.setDamageValue(Math.min(stack.getMaxDamage() - 1, damage));
                }
            } else {
                stack = registries == null
                        ? ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(stackData)).getOrThrow()
                        : ItemStack.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, registries),
                                JsonParser.parseString(stackData)).getOrThrow();
            }
            if (stack.isEmpty() || !itemId.equals(BuiltInRegistries.ITEM
                    .getKey(stack.getItem()).toString())) return ItemStack.EMPTY;
            stack.setCount(Math.min(Math.max(1, Math.min(64, maxStackSize)), count));
            return stack;
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }
}
