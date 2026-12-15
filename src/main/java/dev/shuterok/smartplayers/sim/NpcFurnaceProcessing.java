package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/** Real furnace and blast-furnace processing using the vanilla block-entity tick. */
public final class NpcFurnaceProcessing {
    private static final int INPUT_SLOT = 0;
    private static final int FUEL_SLOT = 1;
    private static final int RESULT_SLOT = 2;

    private NpcFurnaceProcessing() {
    }

    public static BlockPos workPosition(ServerLevel level, NpcProfile profile) {
        BlockPos blast = smithyBlastFurnacePosition(profile);
        if (blast != null && level != null && level.hasChunkAt(blast)
                && level.getBlockState(blast).is(Blocks.BLAST_FURNACE)) {
            return NpcSettlementBuilder.facilityWorkPosition(profile, "smithy");
        }
        if (homeFurnacePosition(level, profile) != null) {
            return NpcHomeFurnishing.furnaceWorkPosition(profile);
        }
        return null;
    }

    public static boolean canProgress(ServerLevel level, NpcProfile profile) {
        AbstractFurnaceBlockEntity furnace = furnace(level, profile);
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

    public static boolean workAtHomeFurnace(ServerLevel level, NpcProfile profile) {
        AbstractFurnaceBlockEntity furnace = furnace(level, profile);
        if (furnace == null) return false;

        ItemStack output = furnace.getItem(RESULT_SLOT);
        if (!output.isEmpty()) {
            String outputId = BuiltInRegistries.ITEM.getKey(output.getItem()).toString();
            int transferCount = output.getCount();
            if (profile.canAddItem(outputId, transferCount)) {
                int before = profile.countItem(outputId);
                profile.addItem(outputId, transferCount);
                int accepted = profile.countItem(outputId) - before;
                if (accepted == transferCount) {
                    ItemStack remainder = output.copy();
                    remainder.shrink(transferCount);
                    furnace.setItem(RESULT_SLOT, remainder.isEmpty() ? ItemStack.EMPTY : remainder);
                    update(level, furnace);
                    profile.lastAction = "collected smelted " + outputId + " from a real settlement furnace";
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
                    update(level, furnace);
                    profile.lastAction = "loaded " + raw + " into a real vanilla furnace";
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
                    update(level, furnace);
                    profile.lastAction = "fuelled a real settlement furnace with " + fuelId;
                    return true;
                }
            }
        }
        return false;
    }

    private static AbstractFurnaceBlockEntity furnace(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeBuilt
                || !NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    level.dimension().identifier().toString())) return null;

        BlockPos blast = smithyBlastFurnacePosition(profile);
        if (blast != null && level.hasChunkAt(blast)
                && level.getBlockState(blast).is(Blocks.BLAST_FURNACE)
                && level.getBlockEntity(blast) instanceof AbstractFurnaceBlockEntity blockEntity) {
            return blockEntity;
        }

        BlockPos home = homeFurnacePosition(level, profile);
        if (home != null && level.getBlockEntity(home) instanceof FurnaceBlockEntity furnace) return furnace;
        return null;
    }

    private static BlockPos smithyBlastFurnacePosition(NpcProfile profile) {
        BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "smithy");
        return base == null ? null : base.offset(-1, 1, -1);
    }

    private static BlockPos homeFurnacePosition(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeFurnished
                || profile.structureSites == null
                || !profile.structureSites.getOrDefault("home_furnace", "").startsWith("built|")) return null;
        BlockPos position = NpcHomeFurnishing.furnacePosition(profile);
        if (position == null || !level.hasChunkAt(position)
                || !level.getBlockState(position).is(Blocks.FURNACE)) return null;
        return position;
    }

    private static void update(ServerLevel level, AbstractFurnaceBlockEntity furnace) {
        furnace.setChanged();
        level.sendBlockUpdated(furnace.getBlockPos(), furnace.getBlockState(),
                furnace.getBlockState(), 3);
    }

    private static int countSmeltable(NpcProfile profile) {
        return profile.countItem("minecraft:raw_iron")
                + profile.countItem("minecraft:raw_gold")
                + profile.countItem("minecraft:raw_copper")
                + profile.countItem("minecraft:ancient_debris");
    }

    private static String nextSmeltable(NpcProfile profile) {
        if (profile.countItem("minecraft:raw_iron") > 0) return "minecraft:raw_iron";
        if (profile.countItem("minecraft:raw_gold") > 0) return "minecraft:raw_gold";
        if (profile.countItem("minecraft:raw_copper") > 0) return "minecraft:raw_copper";
        if (profile.countItem("minecraft:ancient_debris") > 0) return "minecraft:ancient_debris";
        return "";
    }

    /**
     * Lets an NPC with stored raw iron gather real coal when its home furnace cannot
     * smelt the iron needed for a diamond-mining pickaxe. Already loaded fuel is respected.
     */
    public static boolean needsCoalForStoredIron(ServerLevel level, NpcProfile profile) {
        AbstractFurnaceBlockEntity furnace = furnace(level, profile);
        if (profile == null) return false;
        boolean rawIronPending = pendingRawIronCount(level, profile) > 0;
        if (!rawIronPending) return false;

        // Preserve the earlier three-ingot pickaxe chain and also fuel the longer
        // strategic iron-armor chain. The goal only asks for fuel while iron remains
        // to be converted; an already fuelled real furnace is left alone.
        int processedIron = profile.countItem("minecraft:iron_ingot")
                + pendingFurnaceIronIngotCount(level, profile);
        boolean needsArmorIron = dev.shuterok.smartplayers.ai.NpcStrategicPlanner.hasIronArmorGoal(profile)
                && processedIron < dev.shuterok.smartplayers.sim.NpcArmorCrafting.missingIronIngots(profile);
        boolean needsMiningIron = dev.shuterok.smartplayers.sim.NpcRecipeCrafting.needsIronOreForDiamondPickaxe(profile)
                && processedIron < 3;
        if (!needsArmorIron && !needsMiningIron) return false;
        // A live NPC must have an actual built furnace before mining fuel for it.
        // Virtual/off-screen planning passes a null level and burns its persisted fuel counter.
        if (level != null && furnace == null) return false;
        return level == null || (furnace.getItem(FUEL_SLOT).isEmpty() && !hasFuel(profile));
    }

    /** Iron ingots finished in the furnace output slot but not yet collected. */
    public static int pendingFurnaceIronIngotCount(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null) return 0;
        AbstractFurnaceBlockEntity furnace = furnace(level, profile);
        if (furnace == null) return 0;
        ItemStack output = furnace.getItem(RESULT_SLOT);
        return output.is(Items.IRON_INGOT) ? output.getCount() : 0;
    }

    /** Raw iron in the personal inventory plus any stack already loaded into the real furnace. */
    public static int pendingRawIronCount(ServerLevel level, NpcProfile profile) {
        if (profile == null) return 0;
        int count = profile.countItem("minecraft:raw_iron");
        AbstractFurnaceBlockEntity furnace = level == null ? null : furnace(level, profile);
        if (furnace != null && furnace.getItem(INPUT_SLOT).is(Items.RAW_IRON)) {
            count += furnace.getItem(INPUT_SLOT).getCount();
        }
        return count;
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
