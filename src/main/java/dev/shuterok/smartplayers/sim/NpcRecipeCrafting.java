package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Uses the live world's vanilla recipe manager and a real home crafting table.
 * Ingredients are removed atomically from the saved NPC inventory; recipe outputs and
 * remainder stacks are the actual results returned by Minecraft's crafting recipes.
 */
public final class NpcRecipeCrafting {
    private NpcRecipeCrafting() {
    }

    private record CraftResult(CraftingInput input, RecipeHolder<CraftingRecipe> recipe,
                               ItemStack output, Map<String, Integer> ingredients) {
    }

    public static BlockPos workPosition(NpcProfile profile) {
        BlockPos table = craftingTablePosition(profile);
        return table == null ? null : table.offset(0, 0, 1);
    }

    private static BlockPos craftingTablePosition(NpcProfile profile) {
        if (profile == null) return null;
        if (profile.homeFurnished && profile.structureSites != null
                && profile.structureSites.getOrDefault("home_crafting_table", "").startsWith("built|")) {
            return NpcHomeFurnishing.craftingTablePosition(profile);
        }
        if ("lumberjack".equals(profile.profession)
                && NpcSettlementBuilder.hasBuiltFacility(profile, "sawmill")) {
            BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "sawmill");
            return base == null ? null : base.offset(1, 1, -1);
        }
        if (NpcSettlementBuilder.hasBuiltFacility(profile, "workshop")) {
            BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "workshop");
            return base == null ? null : base.offset(-1, 1, -1);
        }
        if (NpcSettlementBuilder.hasBuiltFacility(profile, "sawmill")) {
            BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "sawmill");
            return base == null ? null : base.offset(1, 1, -1);
        }
        return null;
    }

    private static boolean hasSawmill(NpcProfile profile) {
        return NpcSettlementBuilder.hasBuiltFacility(profile, "sawmill");
    }

    private static boolean wantsEnchantingHall(NpcProfile profile) {
        return profile != null
                && "enchanting_hall".equals(NpcSettlementBuilder.nextDesiredFacilityId(profile));
    }

    private static int booksNeededForEnchantingHall(NpcProfile profile) {
        int missingShelves = Math.max(0, 15 - profile.countItem("minecraft:bookshelf"));
        int tableBook = profile.countItem("minecraft:enchanting_table") == 0 ? 1 : 0;
        return missingShelves * 3 + tableBook;
    }

    private static int totalPlanks(NpcProfile profile) {
        int result = 0;
        for (String id : profile.itemIds()) {
            if (id.endsWith("_planks")) result += profile.countItem(id);
        }
        return result;
    }

    private static ItemStack availablePlankStack(NpcProfile profile) {
        for (String id : profile.itemIds()) {
            if (!id.endsWith("_planks") || profile.countItem(id) < 6) continue;
            try {
                var item = BuiltInRegistries.ITEM.getValue(
                        net.minecraft.resources.Identifier.parse(id));
                if (item != Items.AIR) return new ItemStack(item);
            } catch (RuntimeException ignored) {
                // Invalid/legacy item ids are skipped; no synthetic plank is created.
            }
        }
        return ItemStack.EMPTY;
    }

    public static boolean needsSugarCane(NpcProfile profile) {
        return wantsEnchantingHall(profile)
                && profile.countItem("minecraft:book") < booksNeededForEnchantingHall(profile)
                && profile.countItem("minecraft:paper") < 3
                && profile.countItem("minecraft:sugar_cane") < 3;
    }

    public static boolean needsLeather(NpcProfile profile) {
        return wantsEnchantingHall(profile)
                && profile.countItem("minecraft:book") < booksNeededForEnchantingHall(profile)
                && profile.countItem("minecraft:paper") >= 3
                && profile.countItem("minecraft:leather") < 1;
    }

    public static boolean needsObsidian(NpcProfile profile) {
        return wantsEnchantingHall(profile)
                && profile.countItem("minecraft:bookshelf") >= 15
                && profile.countItem("minecraft:enchanting_table") == 0
                && profile.countItem("minecraft:book") >= 1
                && profile.countItem("minecraft:obsidian") < 4;
    }

    /**
     * The enchanting table costs two diamonds. If the NPC does not already own a
     * usable diamond/netherite pickaxe, it also needs three diamonds to make one
     * before it can harvest the four obsidian blocks through vanilla rules.
     */
    public static int requiredDiamondsForEnchantingTable(NpcProfile profile) {
        return NpcToolCrafting.hasPickaxeAtTier(profile, 4) ? 2 : 5;
    }

    public static boolean needsDiamonds(NpcProfile profile) {
        return wantsEnchantingHall(profile)
                && profile.countItem("minecraft:bookshelf") >= 15
                && profile.countItem("minecraft:enchanting_table") == 0
                && profile.countItem("minecraft:book") >= 1
                && profile.countItem("minecraft:diamond") < requiredDiamondsForEnchantingTable(profile);
    }

    /** A stone-or-better pickaxe can mine iron ore for the iron pickaxe needed for diamonds. */
    public static boolean needsIronOreForDiamondPickaxe(NpcProfile profile) {
        return needsDiamonds(profile)
                && !NpcToolCrafting.hasPickaxeAtTier(profile, 3)
                && profile.countItem("minecraft:iron_ingot")
                    + profile.countItem("minecraft:raw_iron") < 3;
    }

    /** A wooden pickaxe can gather the cobblestone needed to craft a stone pickaxe. */
    public static boolean needsCobblestoneForMiningPickaxe(NpcProfile profile) {
        return needsDiamonds(profile)
                && !NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                && profile.countItem("minecraft:cobblestone") < 3;
    }

    private static boolean needsPlanksForEnchantingHall(NpcProfile profile) {
        return wantsEnchantingHall(profile)
                && profile.countItem("minecraft:bookshelf") < 15
                && profile.countItem("minecraft:book") >= 3
                && totalPlanks(profile) < 6;
    }

    public static boolean needsEnchantingIngredient(NpcProfile profile, String itemId) {
        if (profile == null || itemId == null) return false;
        return switch (itemId) {
            case "minecraft:sugar_cane" -> needsSugarCane(profile);
            case "minecraft:leather" -> needsLeather(profile);
            case "minecraft:paper" -> wantsEnchantingHall(profile)
                    && profile.countItem("minecraft:book") < booksNeededForEnchantingHall(profile)
                    && profile.countItem("minecraft:paper") < 3;
            case "minecraft:book" -> wantsEnchantingHall(profile)
                    && (profile.countItem("minecraft:book") < booksNeededForEnchantingHall(profile)
                        || (profile.countItem("minecraft:bookshelf") >= 15
                            && profile.countItem("minecraft:enchanting_table") == 0));
            case "minecraft:obsidian" -> needsObsidian(profile);
            case "minecraft:diamond" -> needsDiamonds(profile);
            case "minecraft:bookshelf" -> wantsEnchantingHall(profile)
                    && profile.countItem("minecraft:bookshelf") < 15;
            default -> false;
        };
    }

    public static boolean canProgress(ServerLevel level, NpcProfile profile) {
        return hasRealCraftingTable(level, profile) && findNextRecipe(level, profile) != null;
    }

    /** Performs exactly one recipe from the currently loaded vanilla crafting data pack. */
    public static boolean workAtCraftingTable(ServerLevel level, NpcProfile profile) {
        if (!hasRealCraftingTable(level, profile)) return false;
        CraftResult craft = findNextRecipe(level, profile);
        if (craft == null || craft.output().isEmpty()
                || !profile.canAddStack(craft.output())) return false;

        List<ItemStack> remainders = craft.recipe().value().getRemainingItems(craft.input());
        for (ItemStack remainder : remainders) {
            if (!remainder.isEmpty() && !profile.canAddStack(remainder)) return false;
        }

        Map<String, Integer> consumed = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> ingredient : craft.ingredients().entrySet()) {
            if (!profile.takeItem(ingredient.getKey(), ingredient.getValue())) {
                consumed.forEach(profile::addItem);
                return false;
            }
            consumed.put(ingredient.getKey(), ingredient.getValue());
        }

        int outputAccepted = profile.addStack(craft.output());
        if (outputAccepted != craft.output().getCount()) {
            consumed.forEach(profile::addItem);
            return false;
        }

        for (ItemStack remainder : remainders) {
            if (!remainder.isEmpty() && profile.addStack(remainder) != remainder.getCount()) {
                return false;
            }
        }

        String outputId = BuiltInRegistries.ITEM.getKey(craft.output().getItem()).toString();
        String workplace = NpcSettlementBuilder.hasBuiltFacility(profile, "sawmill")
                && hasSawmill(profile) ? "sawmill"
                : NpcSettlementBuilder.hasBuiltFacility(profile, "workshop") ? "workshop"
                : "home crafting table";
        profile.lastAction = "crafted " + outputId
                + " from a vanilla recipe at the real " + workplace;
        return true;
    }

    private static CraftResult findEnchantingHallRecipe(ServerLevel level, NpcProfile profile) {
        if (!wantsEnchantingHall(profile)) return null;

        int booksNeeded = booksNeededForEnchantingHall(profile);
        if (profile.countItem("minecraft:book") < booksNeeded) {
            if (profile.countItem("minecraft:paper") >= 3
                    && profile.countItem("minecraft:leather") >= 1) {
                List<ItemStack> grid = emptyGrid();
                grid.set(0, new ItemStack(Items.PAPER));
                grid.set(1, new ItemStack(Items.PAPER));
                grid.set(3, new ItemStack(Items.PAPER));
                grid.set(4, new ItemStack(Items.LEATHER));
                CraftResult result = recipe(level, grid);
                if (isResult(result, Items.BOOK)) return result;
            }

            if (profile.countItem("minecraft:sugar_cane") >= 3
                    && profile.countItem("minecraft:paper") < 3) {
                List<ItemStack> grid = emptyGrid();
                grid.set(3, new ItemStack(Items.SUGAR_CANE));
                grid.set(4, new ItemStack(Items.SUGAR_CANE));
                grid.set(5, new ItemStack(Items.SUGAR_CANE));
                CraftResult result = recipe(level, grid);
                if (isResult(result, Items.PAPER)) return result;
            }
        }

        if (profile.countItem("minecraft:bookshelf") < 15
                && profile.countItem("minecraft:book") >= 3
                && totalPlanks(profile) >= 6) {
            ItemStack planks = availablePlankStack(profile);
            if (planks.isEmpty()) return null;
            List<ItemStack> grid = emptyGrid();
            for (int slot : new int[]{0, 1, 2, 6, 7, 8}) {
                grid.set(slot, planks.copy());
            }
            for (int slot : new int[]{3, 4, 5}) grid.set(slot, new ItemStack(Items.BOOK));
            CraftResult result = recipe(level, grid);
            if (result != null && result.output().is(Items.BOOKSHELF)) return result;
        }

        if (profile.countItem("minecraft:bookshelf") >= 15
                && profile.countItem("minecraft:enchanting_table") == 0
                && profile.countItem("minecraft:book") >= 1
                && profile.countItem("minecraft:diamond") >= 2
                && profile.countItem("minecraft:obsidian") >= 4) {
            List<ItemStack> grid = emptyGrid();
            grid.set(1, new ItemStack(Items.BOOK));
            grid.set(3, new ItemStack(Items.DIAMOND));
            grid.set(4, new ItemStack(Items.OBSIDIAN));
            grid.set(5, new ItemStack(Items.DIAMOND));
            grid.set(6, new ItemStack(Items.OBSIDIAN));
            grid.set(7, new ItemStack(Items.OBSIDIAN));
            grid.set(8, new ItemStack(Items.OBSIDIAN));
            CraftResult result = recipe(level, grid);
            if (result != null && result.output().is(Items.ENCHANTING_TABLE)) return result;
        }
        return null;
    }

    private static CraftResult findNextRecipe(ServerLevel level, NpcProfile profile) {
        CraftResult enchantingMaterial = findEnchantingHallRecipe(level, profile);
        if (enchantingMaterial != null) return enchantingMaterial;

        // A sawmill or an NPC's real crafting table can turn actual logs into planks
        // through the loaded vanilla recipe manager. Do not consume construction wood
        // for the enchanting hall until its remaining bookshelf budget is known.
        if (hasSawmill(profile) || needsPlanksForEnchantingHall(profile)) {
            for (String itemId : profile.itemIds()) {
                String path = itemId.substring(itemId.indexOf(':') + 1);
                String expectedOutputPath;
                if (path.endsWith("_log")) expectedOutputPath = path.substring(0, path.length() - 4) + "_planks";
                else if (path.endsWith("_stem")) expectedOutputPath = path.substring(0, path.length() - 5) + "_planks";
                else if (path.endsWith("_hyphae")) expectedOutputPath = path.substring(0, path.length() - 7) + "_planks";
                else continue;
                if (profile.countItem(itemId) <= 0) continue;
                var logItem = BuiltInRegistries.ITEM.getValue(
                        net.minecraft.resources.Identifier.parse(itemId));
                if (logItem == Items.AIR) continue;
                List<ItemStack> grid = emptyGrid();
                grid.set(0, new ItemStack(logItem));
                CraftResult result = recipe(level, grid);
                if (result != null && expectedOutputPath.equals(
                        BuiltInRegistries.ITEM.getKey(result.output().getItem()).getPath())) return result;
            }
        }

        // Bow: three strings and three sticks in the vanilla shaped recipe.
        if (profile.countItem("minecraft:bow") == 0
                && profile.countItem("minecraft:string") >= 3
                && profile.countItem("minecraft:stick") >= 3) {
            List<ItemStack> grid = emptyGrid();
            grid.set(0, new ItemStack(Items.STRING));
            grid.set(1, new ItemStack(Items.STICK));
            grid.set(3, new ItemStack(Items.STRING));
            grid.set(5, new ItemStack(Items.STICK));
            grid.set(6, new ItemStack(Items.STRING));
            grid.set(7, new ItemStack(Items.STICK));
            CraftResult result = recipe(level, grid);
            if (isResult(result, Items.BOW)) return result;
        }

        // Four arrows: the vanilla flint/stick/feather vertical recipe.
        if (profile.countItem("minecraft:bow") > 0
                && profile.countItem("minecraft:arrow") < 8
                && profile.countItem("minecraft:flint") > 0
                && profile.countItem("minecraft:stick") > 0
                && profile.countItem("minecraft:feather") > 0) {
            List<ItemStack> grid = emptyGrid();
            grid.set(1, new ItemStack(Items.FLINT));
            grid.set(4, new ItemStack(Items.STICK));
            grid.set(7, new ItemStack(Items.FEATHER));
            CraftResult result = recipe(level, grid);
            if (isResult(result, Items.ARROW)) return result;
        }

        // Flint and steel: try the vanilla diagonal in both orientations; the recipe
        // manager decides whether the shaped/shapeless recipe matches.
        if (profile.countItem("minecraft:flint") > 0
                && profile.countItem("minecraft:iron_ingot") > 0
                && profile.countItem("minecraft:flint_and_steel") == 0) {
            for (int[] slots : new int[][]{{1, 3}, {3, 1}, {0, 4}, {4, 0}}) {
                List<ItemStack> grid = emptyGrid();
                grid.set(slots[0], new ItemStack(Items.FLINT));
                grid.set(slots[1], new ItemStack(Items.IRON_INGOT));
                CraftResult result = recipe(level, grid);
                if (isResult(result, Items.FLINT_AND_STEEL)) return result;
            }
        }

        // Bucket: the vanilla V-shaped three-ingot recipe.
        if (profile.countItem("minecraft:iron_ingot") >= 3
                && profile.countItem("minecraft:bucket") == 0) {
            List<ItemStack> grid = emptyGrid();
            grid.set(0, new ItemStack(Items.IRON_INGOT));
            grid.set(2, new ItemStack(Items.IRON_INGOT));
            grid.set(4, new ItemStack(Items.IRON_INGOT));
            CraftResult result = recipe(level, grid);
            if (isResult(result, Items.BUCKET)) return result;
        }

        boolean hasDiamondGear = (profile.equippedTool != null
                && profile.equippedTool.contains(":diamond_"))
                || java.util.stream.Stream.of(profile.helmet, profile.chestplate,
                        profile.leggings, profile.boots).anyMatch(id -> id != null && id.contains("diamond_"));
        if (hasDiamondGear && profile.countItem("minecraft:netherite_scrap") >= 4
                && profile.countItem("minecraft:gold_ingot") >= 4
                && profile.countItem("minecraft:netherite_ingot") == 0) {
            List<ItemStack> grid = emptyGrid();
            for (int index = 0; index < 4; index++) grid.set(index, new ItemStack(Items.NETHERITE_SCRAP));
            for (int index = 4; index < 8; index++) grid.set(index, new ItemStack(Items.GOLD_INGOT));
            CraftResult result = recipe(level, grid);
            if (isResult(result, Items.NETHERITE_INGOT)) return result;
        }

        if (profile.countItem("minecraft:gold_nugget") >= 9
                && profile.inventoryRoomForItem("minecraft:gold_ingot") >= 1) {
            List<ItemStack> grid = emptyGrid();
            for (int index = 0; index < grid.size(); index++) grid.set(index, new ItemStack(Items.GOLD_NUGGET));
            CraftResult result = recipe(level, grid);
            if (isResult(result, Items.GOLD_INGOT)) return result;
        }
        return null;
    }

    private static CraftResult recipe(ServerLevel level, List<ItemStack> grid) {
        CraftingInput input = CraftingInput.of(3, 3, grid);
        Optional<RecipeHolder<CraftingRecipe>> matching = level.getServer().getRecipeManager()
                .getRecipeFor(RecipeType.CRAFTING, input, level);
        if (matching.isEmpty()) return null;

        ItemStack output = matching.get().value().assemble(input);
        if (output.isEmpty()) return null;
        Map<String, Integer> ingredients = new LinkedHashMap<>();
        for (ItemStack stack : input.items()) {
            if (stack.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            ingredients.merge(id, stack.getCount(), Integer::sum);
        }
        return new CraftResult(input, matching.get(), output, ingredients);
    }

    private static boolean isResult(CraftResult result, net.minecraft.world.item.Item expected) {
        return result != null && !result.output().isEmpty() && result.output().is(expected);
    }

    private static List<ItemStack> emptyGrid() {
        List<ItemStack> grid = new ArrayList<>(9);
        for (int index = 0; index < 9; index++) grid.add(ItemStack.EMPTY);
        return grid;
    }

    public static boolean hasRealCraftingTable(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.homeBuilt
                || !NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    level.dimension().identifier().toString())) return false;
        BlockPos pos = craftingTablePosition(profile);
        return pos != null && level.hasChunkAt(pos)
                && level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.CRAFTING_TABLE);
    }
}
