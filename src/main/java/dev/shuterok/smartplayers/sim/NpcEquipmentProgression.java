package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.item.crafting.SmithingRecipeInput;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** Real anvils and smithing tables for component-preserving NPC gear progression. */
public final class NpcEquipmentProgression {
    private static final String SMITHY = "smithy";
    private static final int ANVIL_LEVEL_BASE = 2;

    private NpcEquipmentProgression() {
    }

    private record Gear(String slot, String itemId, ItemStack stack) {
    }
    private record EnchantmentChange(Holder<Enchantment> holder, int level) {
    }

    public static BlockPos workPosition(NpcProfile profile) {
        return NpcSettlementBuilder.facilityWorkPosition(profile, SMITHY);
    }

    public static BlockPos anvilPosition(NpcProfile profile) {
        BlockPos base = NpcSettlementBuilder.facilityPosition(profile, SMITHY);
        return base == null ? null : base.offset(1, 1, -1);
    }

    public static BlockPos smithingTablePosition(NpcProfile profile) {
        BlockPos base = NpcSettlementBuilder.facilityPosition(profile, SMITHY);
        return base == null ? null : base.offset(0, 1, -2);
    }

    public static boolean canProgress(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !NpcSettlementBuilder.hasBuiltFacility(profile, SMITHY)) {
            return false;
        }
        BlockPos anvil = anvilPosition(profile);
        if (!isAnvil(level, anvil)) return false;
        if (hasApplicableBook(profile, level) || canCombine(profile, level) || canRepair(profile, level)) return true;

        BlockPos smithing = smithingTablePosition(profile);
        return smithing != null && level.hasChunkAt(smithing)
                && level.getBlockState(smithing).is(Blocks.SMITHING_TABLE)
                && canUpgradeToNetherite(profile, level);
    }

    public static boolean workAtFacility(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null
                || !NpcSettlementBuilder.hasBuiltFacility(profile, SMITHY)
                || !isAnvil(level, anvilPosition(profile))) return false;

        BlockPos smithing = smithingTablePosition(profile);
        if (smithing != null && level.hasChunkAt(smithing)
                && level.getBlockState(smithing).is(Blocks.SMITHING_TABLE)
                && upgradeToNetherite(level, profile)) return true;
        if (applyEnchantedBook(level, profile)) return true;
        if (combineMatchingEquipment(level, profile)) return true;
        return repairOneItem(level, profile);
    }

    private static boolean isAnvil(ServerLevel level, BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos)) return false;
        var state = level.getBlockState(pos);
        return state.is(Blocks.ANVIL) || state.is(Blocks.CHIPPED_ANVIL) || state.is(Blocks.DAMAGED_ANVIL);
    }

    private static List<Gear> equippedGear(ServerLevel level, NpcProfile profile) {
        List<Gear> result = new ArrayList<>(5);
        if (profile.equippedTool != null && !profile.equippedTool.isBlank()) {
            ItemStack tool = new NpcStoredStack(profile.equippedTool, 1,
                    profile.equippedToolData, profile.equippedToolDamage)
                    .toItemStack(level.registryAccess());
            if (!tool.isEmpty()) result.add(new Gear("tool", profile.equippedTool, tool));
        }
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String id = NpcArmorCrafting.item(profile, slot);
            if (id.isBlank()) continue;
            ItemStack armor = NpcArmorCrafting.equippedStack(profile, slot, level.registryAccess());
            if (!armor.isEmpty()) result.add(new Gear(slot, id, armor));
        }
        return result;
    }

    private record SmithingUpgrade(Gear gear, ItemStack output) {
    }

    private static SmithingUpgrade matchingNetheriteUpgrade(ServerLevel level, Gear gear) {
        if (level == null || gear == null || !gear.itemId().contains(":diamond_")) return null;
        SmithingRecipeInput input = new SmithingRecipeInput(
                new ItemStack(Items.NETHERITE_UPGRADE_SMITHING_TEMPLATE),
                gear.stack().copy(),
                new ItemStack(Items.NETHERITE_INGOT));
        java.util.Optional<RecipeHolder<SmithingRecipe>> matching = level.getServer()
                .getRecipeManager().getRecipeFor(RecipeType.SMITHING, input, level);
        if (matching.isEmpty()) return null;

        ItemStack output = matching.get().value().assemble(input);
        if (output.isEmpty()) return null;
        String outputId = BuiltInRegistries.ITEM.getKey(output.getItem()).toString();
        if (!outputId.startsWith("minecraft:netherite_")) return null;
        return new SmithingUpgrade(gear, output);
    }

    private static boolean canUpgradeToNetherite(NpcProfile profile, ServerLevel level) {
        if (profile.countItem("minecraft:netherite_upgrade_smithing_template") <= 0
                || profile.countItem("minecraft:netherite_ingot") <= 0) return false;
        for (Gear gear : equippedGear(level, profile)) {
            if (matchingNetheriteUpgrade(level, gear) != null) return true;
        }
        return false;
    }

    private static boolean upgradeToNetherite(ServerLevel level, NpcProfile profile) {
        if (!canUpgradeToNetherite(profile, level)) return false;
        SmithingUpgrade upgrade = equippedGear(level, profile).stream()
                .map(gear -> matchingNetheriteUpgrade(level, gear))
                .filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        if (upgrade == null) return false;

        ItemStack upgraded = upgrade.output();
        String upgradedId = BuiltInRegistries.ITEM.getKey(upgraded.getItem()).toString();
        String payload = NpcStoredStack.encodeSingle(upgraded, level.registryAccess());
        if (payload.isBlank()) return false;
        if (!profile.takeItem("minecraft:netherite_upgrade_smithing_template", 1)) return false;
        if (!profile.takeItem("minecraft:netherite_ingot", 1)) {
            profile.addItem("minecraft:netherite_upgrade_smithing_template", 1);
            return false;
        }

        saveGear(profile, upgrade.gear().slot(), upgradedId, upgraded, payload);
        profile.lastAction = "upgraded " + upgradedId + " using the vanilla smithing transformation";
        return true;
    }

    private static boolean hasApplicableBook(NpcProfile profile, ServerLevel level) {
        if (NpcExperienceProgression.level(profile) < ANVIL_LEVEL_BASE || profile.richInventory == null) return false;
        for (NpcStoredStack stored : profile.richInventory) {
            if (stored == null || !stored.isValid()
                    || !"minecraft:enchanted_book".equals(stored.itemId)) continue;
            ItemStack book = stored.toItemStack(level.registryAccess());
            if (book.isEmpty()) continue;
            ItemEnchantments enchants = EnchantmentHelper.getEnchantmentsForCrafting(book);
            if (enchants.isEmpty()) continue;
            for (Gear gear : equippedGear(level, profile)) {
                if (bookCanImprove(gear.stack(), enchants)) return true;
            }
        }
        return false;
    }

    private static boolean applyEnchantedBook(ServerLevel level, NpcProfile profile) {
        if (profile.richInventory == null) return false;
        for (int bookIndex = 0; bookIndex < profile.richInventory.size(); bookIndex++) {
            NpcStoredStack storedBook = profile.richInventory.get(bookIndex);
            if (storedBook == null || !storedBook.isValid()
                    || !"minecraft:enchanted_book".equals(storedBook.itemId)) continue;
            ItemStack book = storedBook.toItemStack(level.registryAccess());
            if (book.isEmpty()) continue;
            ItemEnchantments enchantments = EnchantmentHelper.getEnchantmentsForCrafting(book);
            if (enchantments.isEmpty()) continue;

            for (Gear gear : equippedGear(level, profile)) {
                ItemStack improved = gear.stack().copy();
                int cost = applyEnchantments(improved, enchantments);
                if (cost <= 0 || NpcExperienceProgression.level(profile) < cost) continue;
                String payload = NpcStoredStack.encodeSingle(improved, level.registryAccess());
                if (payload.isBlank()) continue;

                long experienceBefore = profile.experiencePoints;
                if (!NpcExperienceProgression.spendLevels(profile, cost)) continue;
                if (!consumeRichStack(profile, bookIndex)) {
                    profile.experiencePoints = experienceBefore;
                    return false;
                }
                saveGear(profile, gear.slot(), gear.itemId(), improved, payload);
                profile.lastAction = "applied an enchanted book to " + gear.itemId() + " at the anvil";
                return true;
            }
        }
        return false;
    }

    private static boolean bookCanImprove(ItemStack gear, ItemEnchantments book) {
        return gear != null && !gear.isEmpty() && applyEnchantments(gear.copy(), book) > 0;
    }

    private static int applyEnchantments(ItemStack target, ItemEnchantments offered) {
        if (target == null || target.isEmpty() || !EnchantmentHelper.canStoreEnchantments(target)) return 0;
        ItemEnchantments current = EnchantmentHelper.getEnchantmentsForCrafting(target);
        int cost = 0;
        List<EnchantmentChange> changes = new ArrayList<>();
        for (var entry : offered.entrySet()) {
            Holder<Enchantment> holder = entry.getKey();
            int offeredLevel = entry.getIntValue();
            if (offeredLevel <= 0 || !holder.value().isSupportedItem(target)) continue;

            int previous = current.getLevel(holder);
            int next;
            if (previous > 0) {
                if (previous == offeredLevel) {
                    next = Math.min(holder.value().getMaxLevel(), previous + 1);
                } else {
                    next = Math.max(previous, offeredLevel);
                }
                if (next == previous) continue;
            } else {
                if (!EnchantmentHelper.isEnchantmentCompatible(current.keySet(), holder)) continue;
                next = Math.min(holder.value().getMaxLevel(), offeredLevel);
            }
            changes.add(new EnchantmentChange(holder, next));
            cost += Math.max(1, holder.value().getAnvilCost()) * next;
        }
        if (changes.isEmpty()) return 0;
        EnchantmentHelper.updateEnchantments(target, mutable -> {
            for (EnchantmentChange change : changes) mutable.set(change.holder(), change.level());
        });
        return Math.max(1, cost + 1);
    }

    private static boolean consumeRichStack(NpcProfile profile, int index) {
        if (profile.richInventory == null || index < 0 || index >= profile.richInventory.size()) return false;
        NpcStoredStack stored = profile.richInventory.get(index);
        if (stored == null || stored.count <= 0) return false;
        stored.count--;
        if (stored.count == 0) profile.richInventory.remove(index);
        return true;
    }

    private static boolean canCombine(NpcProfile profile, ServerLevel level) {
        for (Gear gear : equippedGear(level, profile)) {
            if (gear.stack().isDamageableItem() && gear.stack().getDamageValue() > 0
                    && findSpare(profile, level, gear) != null) return true;
        }
        return false;
    }

    private static boolean combineMatchingEquipment(ServerLevel level, NpcProfile profile) {
        for (Gear gear : equippedGear(level, profile)) {
            ItemStack original = gear.stack();
            if (!original.isDamageableItem() || original.getDamageValue() <= 0) continue;
            NpcStoredStack spare = findSpare(profile, level, gear);
            if (spare == null) continue;
            ItemStack second = spare.toItemStack(level.registryAccess());
            if (second.isEmpty()) continue;

            ItemStack combined = original.copy();
            int maximum = combined.getMaxDamage();
            int remaining = Math.max(0, maximum - combined.getDamageValue())
                    + Math.max(0, maximum - second.getDamageValue()) + maximum * 12 / 100;
            combined.setDamageValue(Math.max(0, maximum - Math.min(maximum, remaining)));
            int enchantmentCost = mergeEnchantments(combined, second);
            int levelCost = Math.max(1, ANVIL_LEVEL_BASE + enchantmentCost);
            if (NpcExperienceProgression.level(profile) < levelCost) continue;
            String payload = NpcStoredStack.encodeSingle(combined, level.registryAccess());
            if (payload.isBlank()) continue;

            long experienceBefore = profile.experiencePoints;
            if (!NpcExperienceProgression.spendLevels(profile, levelCost)) continue;
            if (!removeSpare(profile, spare)) {
                profile.experiencePoints = experienceBefore;
                return false;
            }
            saveGear(profile, gear.slot(), gear.itemId(), combined, payload);
            profile.lastAction = "combined matching equipment at the anvil: " + gear.itemId();
            return true;
        }
        return false;
    }

    private static NpcStoredStack findSpare(NpcProfile profile, ServerLevel level, Gear gear) {
        if (profile.richInventory == null) return null;
        for (NpcStoredStack stored : profile.richInventory) {
            if (stored == null || !stored.isValid() || !gear.itemId().equals(stored.itemId)) continue;
            ItemStack spare = stored.toItemStack(level.registryAccess());
            if (!spare.isEmpty() && spare.isDamageableItem()) return stored;
        }
        return null;
    }

    private static boolean removeSpare(NpcProfile profile, NpcStoredStack spare) {
        if (profile.richInventory == null) return false;
        for (int index = 0; index < profile.richInventory.size(); index++) {
            if (profile.richInventory.get(index) == spare) return consumeRichStack(profile, index);
        }
        return false;
    }

    private static int mergeEnchantments(ItemStack target, ItemStack second) {
        return applyEnchantments(target, EnchantmentHelper.getEnchantmentsForCrafting(second));
    }

    private static boolean canRepair(NpcProfile profile, ServerLevel level) {
        if (NpcExperienceProgression.level(profile) < ANVIL_LEVEL_BASE) return false;
        for (Gear gear : equippedGear(level, profile)) {
            if (gear.stack().getMaxDamage() <= 0
                    || gear.stack().getDamageValue() < Math.max(1, gear.stack().getMaxDamage() / 4)) continue;
            String material = repairMaterial(gear.itemId(), profile);
            if (!material.isBlank() && profile.countItem(material) > 0) return true;
        }
        return false;
    }

    private static boolean repairOneItem(ServerLevel level, NpcProfile profile) {
        if (NpcExperienceProgression.level(profile) < ANVIL_LEVEL_BASE) return false;
        for (Gear gear : equippedGear(level, profile)) {
            ItemStack damaged = gear.stack();
            int maximum = damaged.getMaxDamage();
            if (maximum <= 0 || damaged.getDamageValue() < Math.max(1, maximum / 4)) continue;
            String material = repairMaterial(gear.itemId(), profile);
            if (material.isBlank() || profile.countItem(material) <= 0) continue;

            ItemStack repaired = damaged.copy();
            repaired.setDamageValue(Math.max(0, repaired.getDamageValue() - Math.max(1, maximum / 4)));
            String payload = NpcStoredStack.encodeSingle(repaired, level.registryAccess());
            if (payload.isBlank() || !profile.takeItem(material, 1)) continue;
            if (!NpcExperienceProgression.spendLevels(profile, ANVIL_LEVEL_BASE)) {
                profile.addItem(material, 1);
                continue;
            }
            saveGear(profile, gear.slot(), gear.itemId(), repaired, payload);
            profile.lastAction = "repaired " + gear.itemId() + " at the anvil";
            return true;
        }
        return false;
    }

    private static String repairMaterial(String itemId, NpcProfile profile) {
        if (itemId == null || profile == null) return "";
        if (itemId.contains("netherite_")) return "minecraft:netherite_ingot";
        if (itemId.contains("diamond_")) return "minecraft:diamond";
        if (itemId.contains("iron_") || itemId.contains("chainmail_")) return "minecraft:iron_ingot";
        if (itemId.contains("golden_")) return "minecraft:gold_ingot";
        if (itemId.contains("leather_")) return "minecraft:leather";
        if (itemId.contains("stone_")) return "minecraft:cobblestone";
        if (itemId.contains("wooden_")) {
            return profile.itemIds().stream()
                    .filter(id -> id != null && id.endsWith("_planks") && profile.countItem(id) > 0)
                    .findFirst().orElse("");
        }
        return "";
    }

    private static void saveGear(NpcProfile profile, String slot, String itemId,
                                 ItemStack stack, String payload) {
        if ("tool".equals(slot)) {
            profile.equippedTool = itemId;
            profile.equippedToolData = payload;
            profile.equippedToolDamage = stack.getDamageValue();
        } else {
            NpcArmorCrafting.setItem(profile, slot, itemId);
            NpcArmorCrafting.setData(profile, slot, payload);
            NpcArmorCrafting.setDamage(profile, slot, stack.getDamageValue());
        }
    }
}
