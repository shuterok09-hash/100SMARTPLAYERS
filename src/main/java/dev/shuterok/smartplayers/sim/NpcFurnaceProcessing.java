package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/**
 * Moves real raw ores, fuel and ingots through the actual home furnace.
 * FurnaceBlockEntity.serverTick remains responsible for all smelting time and recipes.
 */
public final class NpcFurnaceProcessing {
    private static final int INPUT_SLOT = 0;
    private static final int FUEL_SLOT = 1;
    private static final int RESULT_SLOT = 2;

    private NpcFurnaceProcessing() {
    }

    public static boolean canProgress(ServerLevel level, NpcProfile profile) {
        FurnaceBlockEntity furnace = furnace(level, profile);
        if (furnace == null) return false;
        ItemStack result = furnace.getItem(RESULT_SLOT);
        if (!result.isEmpty()) {
            String id = BuiltInRegistries.ITEM.getKey(result.getItem()).toString();
            if (profile.inventoryRoomForItem(id) >= result.getCount()) return true;
        }

        ItemStack input = furnace.getItem(INPUT_SLOT);
        if (!input.isEmpty() || countSmeltable(profile) > 0) {
            ItemStack fuel = furnace.getItem(FUEL_SLOT);
            return !input.isEmpty() || hasFuel(profile) || !fuel.isEmpty();
        }
        return false;
    }

    /** Performs one inventory transfer; vanilla processes the furnace over ordinary server ticks. */
    public static boolean workAtHomeFurnace(ServerLevel level, NpcProfile profile) {
        FurnaceBlockEntity furnace = furnace(level, profile);
        if (furnace == null) return false;

        ItemStack output = furnace.getItem(RESULT_SLOT);
        if (!output.isEmpty()) {
            String outputId = BuiltInRegistries.ITEM.getKey(output.getItem()).toString();
            int transferCount = output.getCount();
            // Credit the saved inventory before touching the furnace result slot. If the
            // capacity check or add fails, the real vanilla output remains in place.
            if (profile.canAddItem(outputId, transferCount)) {
                int before = profile.countItem(outputId);
                profile.addItem(outputId, transferCount);
                int accepted = profile.countItem(outputId) - before;
                if (accepted == transferCount) {
                    ItemStack remainder = output.copy();
                    remainder.shrink(transferCount);
                    furnace.setItem(RESULT_SLOT, remainder.isEmpty() ? ItemStack.EMPTY : remainder);
                    furnace.setChanged();
                    level.sendBlockUpdated(furnace.getBlockPos(), furnace.getBlockState(),
                            furnace.getBlockState(), 3);
                    profile.lastAction = "collected smelted " + outputId + " from the home furnace";
                    return true;
                }
                if (accepted > 0) profile.takeItem(outputId, accepted);
            }
        }

        ItemStack input = furnace.getItem(INPUT_SLOT);
        if (input.isEmpty()) {
            String raw = nextSmeltable(profile);
            if (!raw.isBlank()) {
                ItemStack stack = new ItemStack(itemForRaw(raw), Math.min(64, profile.countItem(raw)));
                if (!stack.isEmpty() && furnace.canPlaceItem(INPUT_SLOT, stack)
                        && profile.takeItem(raw, stack.getCount())) {
                    furnace.setItem(INPUT_SLOT, stack);
                    furnace.setChanged();
                    level.sendBlockUpdated(furnace.getBlockPos(), furnace.getBlockState(),
                            furnace.getBlockState(), 3);
                    profile.lastAction = "loaded " + raw + " into the real home furnace";
                    return true;
                }
            }
        }

        ItemStack fuel = furnace.getItem(FUEL_SLOT);
        if (fuel.isEmpty()) {
            String fuelId = nextFuel(profile);
            if (!fuelId.isBlank()) {
                ItemStack stack = new ItemStack(itemForFuel(fuelId), 1);
                if (!stack.isEmpty() && furnace.canPlaceItem(FUEL_SLOT, stack)
                        && profile.takeItem(fuelId, 1)) {
                    furnace.setItem(FUEL_SLOT, stack);
                    furnace.setChanged();
                    level.sendBlockUpdated(furnace.getBlockPos(), furnace.getBlockState(),
                            furnace.getBlockState(), 3);
                    profile.lastAction = "fuelled the real home furnace with " + fuelId;
                    return true;
                }
            }
        }
        return false;
    }

    private static FurnaceBlockEntity furnace(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeBuilt || !profile.homeFurnished
                || !NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    level.dimension().identifier().toString())) return null;
        String state = profile.structureSites == null ? ""
                : profile.structureSites.getOrDefault("home_furnace", "");
        if (!state.startsWith("built|")) return null;
        BlockPos position = NpcHomeFurnishing.furnacePosition(profile);
        if (position == null || !level.hasChunkAt(position)
                || !level.getBlockState(position).is(net.minecraft.world.level.block.Blocks.FURNACE)) return null;
        return level.getBlockEntity(position) instanceof FurnaceBlockEntity furnace ? furnace : null;
    }

    private static int countSmeltable(NpcProfile profile) {
        return profile.countItem("minecraft:raw_iron")
                + profile.countItem("minecraft:raw_gold")
                + profile.countItem("minecraft:raw_copper")
                + profile.countItem("minecraft:ancient_debris");
    }

    private static String nextSmeltable(NpcProfile profile) {
        // Preserve the established raw-ore queue; rare Netherite progression resources
        // are smelted after the NPC's already-prioritized iron/gold/copper work.
        if (profile.countItem("minecraft:raw_iron") > 0) return "minecraft:raw_iron";
        if (profile.countItem("minecraft:raw_gold") > 0) return "minecraft:raw_gold";
        if (profile.countItem("minecraft:raw_copper") > 0) return "minecraft:raw_copper";
        if (profile.countItem("minecraft:ancient_debris") > 0) return "minecraft:ancient_debris";
        return "";
    }

    private static boolean hasFuel(NpcProfile profile) {
        return !nextFuel(profile).isBlank();
    }

    private static String nextFuel(NpcProfile profile) {
        if (profile.countItem("minecraft:coal") > 0) return "minecraft:coal";
        if (profile.countItem("minecraft:charcoal") > 0) return "minecraft:charcoal";
        return "";
    }

    private static net.minecraft.world.item.Item itemForRaw(String id) {
        return switch (id) {
            case "minecraft:raw_iron" -> Items.RAW_IRON;
            case "minecraft:raw_gold" -> Items.RAW_GOLD;
            case "minecraft:raw_copper" -> Items.RAW_COPPER;
            case "minecraft:ancient_debris" -> Items.ANCIENT_DEBRIS;
            default -> Items.AIR;
        };
    }

    private static net.minecraft.world.item.Item itemForFuel(String id) {
        return switch (id) {
            case "minecraft:coal" -> Items.COAL;
            case "minecraft:charcoal" -> Items.CHARCOAL;
            default -> Items.AIR;
        };
    }
}
