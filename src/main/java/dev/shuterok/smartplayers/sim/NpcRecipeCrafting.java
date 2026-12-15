package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Ingredient-backed survival recipes used to prepare real vanilla tools and Nether supplies. */
public final class NpcRecipeCrafting {
    private NpcRecipeCrafting() {
    }

    /** Cheap inventory-side decisions do not invent materials or enchantments. */
    public static boolean craftSimpleSurvivalItems(NpcProfile profile) {
        if (profile == null) return false;
        boolean changed = false;
        changed |= craftFlintAndSteel(profile);
        changed |= craftBucket(profile);
        changed |= craftNetheriteIngots(profile);
        changed |= craftGoldIngots(profile);
        return changed;
    }

    public static boolean craftFlintAndSteel(NpcProfile profile) {
        if (profile == null || profile.countItem("minecraft:flint_and_steel") > 0
                || profile.countItem("minecraft:iron_ingot") < 1
                || profile.countItem("minecraft:flint") < 1) return false;
        ItemStack result = new ItemStack(Items.FLINT_AND_STEEL);
        if (!profile.canAddStack(result)) return false;
        if (!profile.takeItem("minecraft:iron_ingot", 1)) return false;
        if (!profile.takeItem("minecraft:flint", 1)) {
            profile.addItem("minecraft:iron_ingot", 1);
            return false;
        }
        if (profile.addStack(result) != 1) {
            profile.addItem("minecraft:iron_ingot", 1);
            profile.addItem("minecraft:flint", 1);
            return false;
        }
        profile.lastAction = "crafted real flint and steel from iron and flint";
        return true;
    }

    public static boolean craftBucket(NpcProfile profile) {
        if (profile == null || profile.countItem("minecraft:bucket") > 0
                || profile.countItem("minecraft:iron_ingot") < 3) return false;
        if (!profile.canAddItem("minecraft:bucket", 1)) return false;
        if (!profile.takeItem("minecraft:iron_ingot", 3)) return false;
        profile.addItem("minecraft:bucket", 1);
        profile.lastAction = "crafted a real iron bucket";
        return true;
    }

    public static boolean craftNetheriteIngots(NpcProfile profile) {
        if (profile == null) return false;
        boolean changed = false;
        while (profile.countItem("minecraft:netherite_scrap") >= 4
                && profile.countItem("minecraft:gold_ingot") >= 4
                && profile.inventoryRoomForItem("minecraft:netherite_ingot") >= 1) {
            if (!profile.takeItem("minecraft:netherite_scrap", 4)) break;
            if (!profile.takeItem("minecraft:gold_ingot", 4)) {
                profile.addItem("minecraft:netherite_scrap", 4);
                break;
            }
            profile.addItem("minecraft:netherite_ingot", 1);
            changed = true;
        }
        if (changed) profile.lastAction = "crafted netherite ingots from four scraps and four gold ingots";
        return changed;
    }

    public static boolean craftGoldIngots(NpcProfile profile) {
        if (profile == null) return false;
        boolean changed = false;
        while (profile.countItem("minecraft:gold_nugget") >= 9
                && profile.inventoryRoomForItem("minecraft:gold_ingot") >= 1) {
            if (!profile.takeItem("minecraft:gold_nugget", 9)) break;
            profile.addItem("minecraft:gold_ingot", 1);
            changed = true;
        }
        if (changed) profile.lastAction = "crafted gold ingots from nine nuggets";
        return changed;
    }

    /** The workbench must physically exist in the NPC's saved home. */
    public static boolean hasRealCraftingTable(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeFurnished
                || !NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    level.dimension().identifier().toString())) return false;
        String record = profile.structureSites == null ? ""
                : profile.structureSites.getOrDefault("home_crafting_table", "");
        if (!record.startsWith("built|")) return false;
        BlockPos pos = NpcHomeFurnishing.craftingTablePosition(profile);
        return pos != null && level.hasChunkAt(pos)
                && level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
    }
}
