package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Material-backed interior finishing for NPC homes. Furniture is crafted into
 * the persistent profile inventory and placed only in the home's loaded interior.
 */
public final class NpcHomeFurnishing {
    private static final String BED = "home_bed";
    private static final String CHEST = "home_chest";
    private static final String TABLE = "home_crafting_table";
    private static final String FURNACE = "home_furnace";
    private static final String LIGHT = "home_light";
    private static final String[] WOOL_COLORS = {
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"
    };

    private NpcHomeFurnishing() {
    }

    public static boolean needsWool(NpcProfile profile) {
        return !neededWoolItemId(profile).isBlank();
    }

    /** Chooses one consistent wool color until the bed recipe is complete. */
    public static String neededWoolItemId(NpcProfile profile) {
        if (profile == null || !profile.homeBuilt || profile.homeFurnished || profile.virtualHomePending
                || isBuilt(profile, BED) || hasBedItem(profile) || findWoolColor(profile) != null) return "";
        String selectedColor = "white";
        int selectedCount = 0;
        for (String color : WOOL_COLORS) {
            int count = profile.countItem("minecraft:" + color + "_wool");
            if (count > selectedCount) {
                selectedColor = color;
                selectedCount = count;
            }
        }
        return "minecraft:" + selectedColor + "_wool";
    }

    public static int woolCount(NpcProfile profile) {
        if (profile == null) return 0;
        return profile.itemIds().stream().filter(id -> id.endsWith("_wool"))
                .mapToInt(profile::countItem).sum();
    }

    /** Crafts at most one furniture item per call, consuming only stored ingredients. */
    /**
     * True only when a furnishing step can consume available materials or actively
     * gather the missing wool using shears that the NPC owns or can craft.
     * Without this gate, an empty NPC would keep selecting furnishing and starve its
     * resource-gathering task.
     */
    public static boolean canProgress(NpcProfile profile) {
        if (profile == null || !profile.homeBuilt || profile.virtualHomePending || profile.homeFurnished) {
            return false;
        }
        if (hasPreparedFurniture(profile)) return true;

        if (!isBuilt(profile, BED) && !hasBedItem(profile)) {
            if (findWoolColor(profile) != null && canMakePlanks(profile, 3)) return true;
            if (needsWool(profile) && (profile.countItem("minecraft:shears") > 0
                    || profile.countItem("minecraft:iron_ingot") >= 2)) return true;
        }
        if (!isBuilt(profile, CHEST) && profile.countItem("minecraft:chest") == 0
                && canMakePlanks(profile, 8)) return true;
        if (!isBuilt(profile, TABLE) && profile.countItem("minecraft:crafting_table") == 0
                && canMakePlanks(profile, 4)) return true;
        if (!isBuilt(profile, FURNACE) && profile.countItem("minecraft:furnace") == 0
                && profile.countItem("minecraft:cobblestone") >= 8) return true;
        return !isBuilt(profile, LIGHT) && profile.countItem("minecraft:torch") == 0
                && profile.countItem("minecraft:coal") >= 1
                && profile.countItem("minecraft:stick") >= 1;
    }

    private static boolean canMakePlanks(NpcProfile profile, int needed) {
        long available = 0L;
        for (String id : profile.itemIds()) {
            if (id == null) continue;
            int count = Math.max(0, profile.countItem(id));
            if (id.endsWith("_planks")) available += count;
            else if (id.endsWith("_log") || id.endsWith("_stem") || id.endsWith("_hyphae")) {
                available += (long) count * 4L;
            }
        }
        return available >= needed;
    }

    public static boolean prepareNextItem(NpcProfile profile) {
        if (profile == null || !profile.homeBuilt || profile.virtualHomePending || profile.homeFurnished) {
            return false;
        }

        if (!isBuilt(profile, BED) && !hasBedItem(profile)) {
            String woolColor = findWoolColor(profile);
            if (woolColor != null && NpcToolCrafting.preparePlanksForHome(profile, 3)
                    && takeAnyPlanks(profile, 3) && profile.takeItem("minecraft:" + woolColor + "_wool", 3)) {
                profile.addItem("minecraft:" + woolColor + "_bed", 1);
                profile.lastAction = "crafted a " + woolColor + " bed for the home";
                return true;
            }
        }

        if (!isBuilt(profile, CHEST) && profile.countItem("minecraft:chest") == 0
                && NpcToolCrafting.preparePlanksForHome(profile, 8)
                && takeAnyPlanks(profile, 8)) {
            profile.addItem("minecraft:chest", 1);
            profile.lastAction = "crafted a home storage chest";
            return true;
        }

        if (!isBuilt(profile, TABLE) && profile.countItem("minecraft:crafting_table") == 0
                && NpcToolCrafting.preparePlanksForHome(profile, 4)
                && takeAnyPlanks(profile, 4)) {
            profile.addItem("minecraft:crafting_table", 1);
            profile.lastAction = "crafted a home crafting table";
            return true;
        }

        if (!isBuilt(profile, FURNACE) && profile.countItem("minecraft:furnace") == 0
                && profile.countItem("minecraft:cobblestone") >= 8
                && profile.takeItem("minecraft:cobblestone", 8)) {
            profile.addItem("minecraft:furnace", 1);
            profile.lastAction = "crafted a home furnace";
            return true;
        }

        if (!isBuilt(profile, LIGHT) && profile.countItem("minecraft:torch") == 0
                && profile.countItem("minecraft:coal") >= 1
                && profile.countItem("minecraft:stick") >= 1
                && profile.takeItem("minecraft:coal", 1)
                && profile.takeItem("minecraft:stick", 1)) {
            profile.addItem("minecraft:torch", 4);
            profile.lastAction = "crafted torches for the home";
            return true;
        }

        return false;
    }

    /** Places one prepared furnishing item in a naturally loaded, empty home interior cell. */
    public static boolean placeNext(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeBuilt || profile.virtualHomePending
                || NpcConstructionManager.active(profile)) return false;
        BlockPos base = new BlockPos(profile.homeX, profile.homeY, profile.homeZ);
        if (!level.hasChunkAt(base)) return false;

        if (!isBuilt(profile, BED)) {
            String bedId = findBedItem(profile);
            if (bedId != null) {
                BlockPos foot = base.offset(-1, 1, -1);
                BlockPos head = base.offset(0, 1, -1);
                if (isClear(level, foot) && isClear(level, head)) {
                    Block bed = block(bedId, Blocks.AIR);
                    if (bed instanceof BedBlock && profile.takeItem(bedId, 1)) {
                        BlockState footState = bed.defaultBlockState()
                                .setValue(BedBlock.FACING, Direction.EAST)
                                .setValue(BedBlock.PART, BedPart.FOOT)
                                .setValue(BedBlock.OCCUPIED, false);
                        BlockState headState = footState.setValue(BedBlock.PART, BedPart.HEAD);
                        level.setBlock(foot, footState, 3);
                        level.setBlock(head, headState, 3);
                        markBuilt(profile, BED, base);
                        return finishOne(level, profile, "placed a bed in the home");
                    }
                }
            }
        }

        if (!isBuilt(profile, CHEST) && profile.countItem("minecraft:chest") > 0) {
            BlockPos pos = base.offset(1, 1, -1);
            if (isClear(level, pos) && profile.takeItem("minecraft:chest", 1)) {
                level.setBlock(pos, Blocks.CHEST.defaultBlockState(), 3);
                markBuilt(profile, CHEST, base);
                return finishOne(level, profile, "placed a storage chest in the home");
            }
        }

        if (!isBuilt(profile, TABLE) && profile.countItem("minecraft:crafting_table") > 0) {
            BlockPos pos = base.offset(1, 1, 1);
            if (isClear(level, pos) && profile.takeItem("minecraft:crafting_table", 1)) {
                level.setBlock(pos, Blocks.CRAFTING_TABLE.defaultBlockState(), 3);
                markBuilt(profile, TABLE, base);
                return finishOne(level, profile, "placed a crafting table in the home");
            }
        }

        if (!isBuilt(profile, FURNACE) && profile.countItem("minecraft:furnace") > 0) {
            BlockPos pos = base.offset(-1, 1, 1);
            if (isClear(level, pos) && profile.takeItem("minecraft:furnace", 1)) {
                level.setBlock(pos, Blocks.FURNACE.defaultBlockState(), 3);
                markBuilt(profile, FURNACE, base);
                return finishOne(level, profile, "placed a furnace in the home");
            }
        }

        if (!isBuilt(profile, LIGHT) && profile.countItem("minecraft:torch") > 0) {
            BlockPos pos = base.offset(0, 1, 0);
            if (isClear(level, pos) && profile.takeItem("minecraft:torch", 1)) {
                level.setBlock(pos, Blocks.TORCH.defaultBlockState(), 3);
                markBuilt(profile, LIGHT, base);
                return finishOne(level, profile, "lit the home");
            }
        }

        refreshComplete(profile);
        return false;
    }

    /** Location of the real crafting table installed during home furnishing. */
    public static BlockPos craftingTablePosition(NpcProfile profile) {
        if (profile == null) return null;
        return new BlockPos(profile.homeX + 1, profile.homeY + 1, profile.homeZ + 1);
    }

    /** Location of the real furnace installed during home furnishing. */
    public static BlockPos furnacePosition(NpcProfile profile) {
        if (profile == null) return null;
        return new BlockPos(profile.homeX - 1, profile.homeY + 1, profile.homeZ + 1);
    }

    /** Location to stand beside the real crafting table installed in the home. */
    public static BlockPos craftingWorkPosition(NpcProfile profile) {
        BlockPos table = craftingTablePosition(profile);
        return table == null ? null : table.offset(0, 0, 1);
    }

    /** Location to stand while interacting with the saved home furnace. */
    public static BlockPos furnaceWorkPosition(NpcProfile profile) {
        return profile == null ? null
                : new BlockPos(profile.homeX, profile.homeY + 1, profile.homeZ + 3);
    }

    public static BlockPos workPosition(NpcProfile profile) {
        if (profile == null) return null;
        int radius = switch (profile.homeTier) {
            case 2 -> 3;
            case 3 -> 4;
            case 4 -> 5;
            default -> 2;
        };
        return new BlockPos(profile.homeX, profile.homeY + 1, profile.homeZ + radius + 2);
    }

    public static boolean hasPreparedFurniture(NpcProfile profile) {
        if (profile == null) return false;
        return (!isBuilt(profile, BED) && hasBedItem(profile))
                || (!isBuilt(profile, CHEST) && profile.countItem("minecraft:chest") > 0)
                || (!isBuilt(profile, TABLE) && profile.countItem("minecraft:crafting_table") > 0)
                || (!isBuilt(profile, FURNACE) && profile.countItem("minecraft:furnace") > 0)
                || (!isBuilt(profile, LIGHT) && profile.countItem("minecraft:torch") > 0);
    }

    private static boolean finishOne(ServerLevel level, NpcProfile profile, String action) {
        profile.lastAction = action;
        refreshComplete(profile);
        SmartPlayersSavedData.get(level.getServer()).changed();
        return true;
    }

    private static void refreshComplete(NpcProfile profile) {
        profile.homeFurnished = isBuilt(profile, BED) && isBuilt(profile, CHEST)
                && isBuilt(profile, TABLE) && isBuilt(profile, FURNACE) && isBuilt(profile, LIGHT);
    }

    private static boolean isBuilt(NpcProfile profile, String key) {
        if (profile.structureSites == null) return false;
        String state = profile.structureSites.getOrDefault(key, "");
        return state.startsWith("built|");
    }

    private static void markBuilt(NpcProfile profile, String key, BlockPos base) {
        if (profile.structureSites == null) profile.structureSites = new java.util.LinkedHashMap<>();
        profile.structureSites.put(key, "built|" + base.getX() + "|" + base.getY() + "|" + base.getZ());
    }

    private static boolean isClear(ServerLevel level, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getBlockState(pos).isAir();
    }

    private static boolean hasBedItem(NpcProfile profile) {
        return findBedItem(profile) != null;
    }

    private static String findBedItem(NpcProfile profile) {
        if (profile == null) return null;
        for (String color : WOOL_COLORS) {
            String bed = "minecraft:" + color + "_bed";
            if (profile.countItem(bed) > 0) return bed;
        }
        return null;
    }

    private static String findWoolColor(NpcProfile profile) {
        if (profile == null) return null;
        for (String color : WOOL_COLORS) {
            if (profile.countItem("minecraft:" + color + "_wool") >= 3) return color;
        }
        return null;
    }

    private static boolean takeAnyPlanks(NpcProfile profile, int amount) {
        int remaining = amount;
        List<String> ids = new ArrayList<>(profile.itemIds());
        for (String id : ids) {
            if (id == null || !id.endsWith("_planks")) continue;
            int take = Math.min(remaining, profile.countItem(id));
            if (take > 0) profile.takeItem(id, take);
            remaining -= take;
            if (remaining == 0) return true;
        }
        return false;
    }

    private static Block block(String id, Block fallback) {
        try {
            Block result = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
            return result == Blocks.AIR ? fallback : result;
        } catch (RuntimeException exception) {
            return fallback;
        }
    }
}
