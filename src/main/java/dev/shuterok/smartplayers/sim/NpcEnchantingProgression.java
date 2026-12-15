package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Real enchanting-table progression for NPCs with a completed, loaded enchanting hall. */
public final class NpcEnchantingProgression {
    private static final String LAPIS = "minecraft:lapis_lazuli";
    private static final int MIN_LAPIS_COST = 1;
    private static final int MIN_BOOKSHELVES = 8;
    private static final List<BlockPos> BOOKSHELF_OFFSETS = List.of(
            new BlockPos(-2, 1, 0), new BlockPos(2, 1, 0),
            new BlockPos(0, 1, -2), new BlockPos(0, 1, 2),
            new BlockPos(-2, 1, -2), new BlockPos(2, 1, -2),
            new BlockPos(-2, 1, 2), new BlockPos(2, 1, 2),
            new BlockPos(-2, 1, -1), new BlockPos(-2, 1, 1),
            new BlockPos(2, 1, -1), new BlockPos(2, 1, 1),
            new BlockPos(-1, 1, -2), new BlockPos(1, 1, -2),
            new BlockPos(-1, 1, 2)
    );

    private NpcEnchantingProgression() {
    }

    /** True when the NPC has XP, lapis, a real hall and unenchanted equipment. */
    public static boolean canEnchant(NpcProfile profile) {
        return canEnchant(profile, null);
    }

    public static boolean canEnchant(NpcProfile profile, HolderLookup.Provider registries) {
        if (profile == null
                || !NpcSettlementBuilder.hasBuiltFacility(profile, "enchanting_hall")
                || NpcExperienceProgression.level(profile) < 1
                || profile.countItem(LAPIS) < MIN_LAPIS_COST) return false;
        return findTarget(profile, registries) != null;
    }

    /**
     * Lightweight market/progression predicate. It deliberately avoids decoding ItemStacks,
     * because market demand and unit tests can run without a bootstrapped game item registry.
     * The actual enchantment attempt still decodes and validates the real vanilla ItemStack.
     */
    public static boolean hasEnchantableEquipment(NpcProfile profile) {
        if (profile == null) return false;
        if (potentiallyEnchantable(profile.equippedTool, profile.equippedToolData)) return true;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            if (potentiallyEnchantable(NpcArmorCrafting.item(profile, slot),
                    NpcArmorCrafting.data(profile, slot))) return true;
        }
        return false;
    }

    private static boolean potentiallyEnchantable(String itemId, String payload) {
        if (itemId == null || itemId.isBlank()) return false;
        String id = itemId.toLowerCase(java.util.Locale.ROOT);
        boolean equipment = id.endsWith("_pickaxe") || id.endsWith("_axe")
                || id.endsWith("_sword") || id.endsWith("_shovel") || id.endsWith("_hoe")
                || id.endsWith("_helmet") || id.endsWith("_chestplate")
                || id.endsWith("_leggings") || id.endsWith("_boots")
                || id.endsWith(":bow") || id.endsWith(":crossbow") || id.endsWith(":trident")
                || id.endsWith(":fishing_rod") || id.endsWith(":shield")
                || id.endsWith(":mace") || id.endsWith(":shears")
                || id.endsWith(":flint_and_steel") || id.endsWith(":brush");
        if (!equipment) return false;
        if (payload == null || payload.isBlank()) return true;
        String normalized = payload.toLowerCase(java.util.Locale.ROOT);
        return !normalized.contains("minecraft:enchantments")
                && !normalized.contains("minecraft:stored_enchantments");
    }

    /** Standing position just beyond the hall's south entrance. */
    public static BlockPos workPosition(NpcProfile profile) {
        return NpcSettlementBuilder.facilityWorkPosition(profile, "enchanting_hall");
    }

    /**
     * Uses vanilla enchantment selection and the strongest affordable table row.
     * The selected row consumes its corresponding lapis and one, two or three XP levels.
     */
    public static boolean enchantAtFacility(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null) return false;
        if (!canEnchant(profile, level.registryAccess())) {
            profile.lastAction = "enchanting unavailable: missing XP, lapis, hall or eligible equipment";
            return false;
        }
        BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "enchanting_hall");
        if (base == null) {
            profile.lastAction = "enchanting failed: completed hall has no saved position";
            return false;
        }

        BlockPos table = base.offset(0, 1, 0);
        if (!level.hasChunkAt(table)
                || !level.getBlockState(table).is(Blocks.ENCHANTING_TABLE)) {
            profile.lastAction = "enchanting failed: the real enchanting table is missing or unloaded";
            return false;
        }

        int bookshelves = 0;
        for (BlockPos offset : BOOKSHELF_OFFSETS) {
            BlockPos shelf = base.offset(offset);
            if (level.hasChunkAt(shelf)
                    && level.getBlockState(shelf).is(Blocks.BOOKSHELF)) bookshelves++;
        }
        if (bookshelves < MIN_BOOKSHELVES) {
            profile.lastAction = "enchanting failed: only " + bookshelves + " bookshelves are in range";
            return false;
        }

        Target target = findTarget(profile, level.registryAccess());
        if (target == null) {
            profile.lastAction = "enchanting failed: no enchantable equipment or book";
            return false;
        }
        RandomSource random = RandomSource.create(level.getSeed()
                ^ profile.uuid.hashCode() ^ level.getGameTime() ^ profile.experiencePoints);
        int enchantmentCost = 0;
        int levelCost = 0;
        int lapisCost = 0;
        // Match the three vanilla enchanting-table rows. Prefer the strongest option the
        // NPC can actually afford; lower rows still work when the NPC is below level 30.
        for (int slot = 2; slot >= 0; slot--) {
            int candidateCost = EnchantmentHelper.getEnchantmentCost(
                    random, slot, bookshelves, target.stack());
            int candidateLapis = slot + 1;
            if (candidateCost > 0
                    && NpcExperienceProgression.level(profile) >= candidateCost
                    && profile.countItem(LAPIS) >= candidateLapis) {
                enchantmentCost = candidateCost;
                levelCost = candidateLapis;
                lapisCost = candidateLapis;
                break;
            }
        }
        if (enchantmentCost <= 0) {
            profile.lastAction = "enchanting deferred: no vanilla table row is affordable with current XP and lapis";
            return false;
        }

        Optional<HolderSet<Enchantment>> preferred = preferredEnchantmentSet(level, profile, target);
        ItemStack enchanted = EnchantmentHelper.enchantItem(
                random, target.stack().copy(), enchantmentCost, level.registryAccess(), preferred);
        if (enchanted.isEmpty() || !EnchantmentHelper.hasAnyEnchantments(enchanted)) {
            profile.lastAction = "enchanting failed: vanilla table found no valid enchantment for "
                    + target.itemId();
            return false;
        }
        enchanted.setCount(1);

        String payload = NpcStoredStack.encodeSingle(enchanted, level.registryAccess());
        if (payload.isBlank()) {
            profile.lastAction = "enchanting failed: could not serialize the enchanted ItemStack";
            return false;
        }
        if ("book".equals(target.slot()) && !profile.canAddStack(enchanted, level.registryAccess())) {
            profile.lastAction = "enchanting deferred: no inventory space for the enchanted book";
            return false;
        }
        long experienceBefore = profile.experiencePoints;
        if (!profile.takeItem(LAPIS, lapisCost)) {
            profile.lastAction = "enchanting failed: could not consume required lapis";
            return false;
        }
        if (!NpcExperienceProgression.spendLevels(profile, levelCost)) {
            profile.addItem(LAPIS, lapisCost);
            profile.lastAction = "enchanting failed: could not consume the selected XP-level cost";
            return false;
        }

        switch (target.slot()) {
            case "book" -> {
                if (!profile.takeItem("minecraft:book", 1)
                        || profile.addStack(enchanted, level.registryAccess()) != 1) {
                    // The save record is authoritative; rollback the exact XP amount if a
                    // same-tick inventory mutation invalidated the preflight capacity check.
                    profile.addItem(LAPIS, lapisCost);
                    profile.experiencePoints = experienceBefore;
                    profile.lastAction = "enchanting rolled back: book inventory changed";
                    return false;
                }
            }
            case "tool" -> {
                profile.equippedToolData = payload;
                profile.equippedToolDamage = enchanted.getDamageValue();
            }
            case "helmet", "chestplate", "leggings", "boots" -> {
                NpcArmorCrafting.setData(profile, target.slot(), payload);
                NpcArmorCrafting.setDamage(profile, target.slot(), enchanted.getDamageValue());
            }
            default -> {
                profile.addItem(LAPIS, lapisCost);
                return false;
            }
        }
        profile.lastAction = "enchanted " + target.itemId() + " at the enchanting hall";
        return true;
    }

    /**
     * Restricts vanilla table rolls to profession- and task-relevant enchantments. Vanilla's
     * own selector still performs item applicability checks, weighted selection and conflict
     * removal (for example Fortune vs Silk Touch, or protection variants).
     */
    private static Optional<HolderSet<Enchantment>> preferredEnchantmentSet(
            ServerLevel level, NpcProfile profile, Target target) {
        List<ResourceKey<Enchantment>> keys = preferredEnchantmentKeys(profile, target.slot(), target.itemId());
        if (keys.isEmpty()) return Optional.empty();
        var lookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        List<Holder<Enchantment>> holders = new ArrayList<>();
        for (ResourceKey<Enchantment> key : keys) {
            holders.add(lookup.getOrThrow(key));
        }
        return holders.isEmpty() ? Optional.empty() : Optional.of(HolderSet.direct(holders));
    }

    /** Stable preference list; it is deliberately not a replacement for vanilla compatibility rules. */
    static List<ResourceKey<Enchantment>> preferredEnchantmentKeys(
            NpcProfile profile, String slot, String itemId) {
        if (profile == null || itemId == null || itemId.isBlank()) return List.of();
        String id = itemId.toLowerCase(java.util.Locale.ROOT);
        boolean nether = NpcDimensionPolicy.isNether(profile.dimensionId);
        List<ResourceKey<Enchantment>> keys = new ArrayList<>();
        if ("book".equals(slot)) {
            switch (profile.profession == null ? "" : profile.profession) {
                case "miner" -> keys.addAll(List.of(Enchantments.EFFICIENCY, Enchantments.FORTUNE,
                        Enchantments.SILK_TOUCH, Enchantments.UNBREAKING, Enchantments.PROTECTION));
                case "lumberjack" -> keys.addAll(List.of(Enchantments.EFFICIENCY, Enchantments.UNBREAKING,
                        Enchantments.FORTUNE, Enchantments.SHARPNESS));
                case "farmer" -> keys.addAll(List.of(Enchantments.EFFICIENCY, Enchantments.FORTUNE,
                        Enchantments.UNBREAKING, Enchantments.PROTECTION));
                case "hunter" -> keys.addAll(List.of(Enchantments.SHARPNESS, Enchantments.SMITE,
                        Enchantments.LOOTING, Enchantments.PROTECTION, Enchantments.UNBREAKING,
                        Enchantments.FIRE_ASPECT));
                default -> keys.addAll(List.of(Enchantments.UNBREAKING, Enchantments.PROTECTION,
                        Enchantments.EFFICIENCY));
            }
            return List.copyOf(keys);
        }

        if ("tool".equals(slot)) {
            if (id.endsWith("_pickaxe")) {
                keys.addAll(List.of(Enchantments.EFFICIENCY, Enchantments.FORTUNE,
                        Enchantments.SILK_TOUCH, Enchantments.UNBREAKING));
            } else if (id.endsWith("_axe")) {
                keys.addAll(List.of(Enchantments.EFFICIENCY, Enchantments.SHARPNESS,
                        Enchantments.FORTUNE, Enchantments.SILK_TOUCH, Enchantments.UNBREAKING));
            } else if (id.endsWith("_sword")) {
                keys.addAll(List.of(Enchantments.SHARPNESS, Enchantments.SMITE,
                        Enchantments.BANE_OF_ARTHROPODS, Enchantments.LOOTING,
                        Enchantments.SWEEPING_EDGE, Enchantments.FIRE_ASPECT,
                        Enchantments.KNOCKBACK, Enchantments.UNBREAKING));
            } else if (id.endsWith("_shovel") || id.endsWith("_hoe")) {
                keys.addAll(List.of(Enchantments.EFFICIENCY, Enchantments.FORTUNE,
                        Enchantments.SILK_TOUCH, Enchantments.UNBREAKING));
            } else if (id.endsWith(":bow")) {
                keys.addAll(List.of(Enchantments.POWER, Enchantments.PUNCH,
                        Enchantments.FLAME, Enchantments.INFINITY, Enchantments.UNBREAKING));
            } else if (id.endsWith(":crossbow")) {
                keys.addAll(List.of(Enchantments.QUICK_CHARGE, Enchantments.PIERCING,
                        Enchantments.MULTISHOT, Enchantments.UNBREAKING));
            } else {
                keys.add(Enchantments.UNBREAKING);
            }
            return List.copyOf(keys);
        }

        if (List.of("helmet", "chestplate", "leggings", "boots").contains(slot)) {
            if (nether) keys.add(Enchantments.FIRE_PROTECTION);
            keys.addAll(List.of(Enchantments.PROTECTION, Enchantments.BLAST_PROTECTION,
                    Enchantments.PROJECTILE_PROTECTION, Enchantments.UNBREAKING,
                    Enchantments.THORNS));
            if ("boots".equals(slot)) {
                keys.addAll(List.of(Enchantments.FEATHER_FALLING, Enchantments.DEPTH_STRIDER,
                        Enchantments.SOUL_SPEED));
            } else if ("helmet".equals(slot)) {
                keys.addAll(List.of(Enchantments.RESPIRATION, Enchantments.AQUA_AFFINITY));
            }
            return List.copyOf(keys);
        }
        return List.of(Enchantments.UNBREAKING);
    }

    private static Target findTarget(NpcProfile profile) {
        return findTarget(profile, null);
    }

    /** Choose the most useful gear for the profession; vanilla still chooses actual enchantments. */
    private static Target findTarget(NpcProfile profile, HolderLookup.Provider registries) {
        if (profile == null) return null;
        Target best = null;
        int bestScore = Integer.MIN_VALUE;

        if (profile.equippedTool != null && !profile.equippedTool.isBlank()) {
            ItemStack tool = new NpcStoredStack(profile.equippedTool, 1,
                    profile.equippedToolData, profile.equippedToolDamage).toItemStack(registries);
            int score = targetScore(profile, "tool", profile.equippedTool, tool);
            if (score > bestScore) {
                best = score < 0 ? best : new Target("tool", profile.equippedTool, tool);
                bestScore = score;
            }
        }
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String id = NpcArmorCrafting.item(profile, slot);
            if (id.isBlank()) continue;
            ItemStack armor = NpcArmorCrafting.equippedStack(profile, slot, registries);
            int score = targetScore(profile, slot, id, armor);
            if (score > bestScore) {
                best = score < 0 ? best : new Target(slot, id, armor);
                bestScore = score;
            }
        }

        // If no equipped item can benefit from another table roll, enchant a real book.
        // Vanilla's item extension transforms it into minecraft:enchanted_book.
        if (best == null && profile.countItem("minecraft:book") > 0) {
            ItemStack book = new ItemStack(Items.BOOK);
            if (EnchantmentHelper.canStoreEnchantments(book)) {
                return new Target("book", "minecraft:book", book);
            }
        }
        return best;
    }

    private static int targetScore(NpcProfile profile, String slot, String itemId, ItemStack stack) {
        if (stack == null || stack.isEmpty() || !EnchantmentHelper.canStoreEnchantments(stack)) return -1;
        String id = itemId.toLowerCase(java.util.Locale.ROOT);
        int score;
        if ("tool".equals(slot)) {
            score = 55;
            if ("miner".equals(profile.profession) && id.endsWith("_pickaxe")) score += 70;
            else if ("lumberjack".equals(profile.profession) && id.endsWith("_axe")) score += 70;
            else if ("farmer".equals(profile.profession) && id.endsWith("_hoe")) score += 70;
            else if ("hunter".equals(profile.profession)
                    && (id.endsWith("_sword") || id.endsWith(":bow") || id.endsWith(":crossbow"))) score += 70;
            else if (id.endsWith("_pickaxe") || id.endsWith("_sword") || id.endsWith("_axe")) score += 12;
        } else {
            score = switch (slot) {
                case "chestplate" -> 52;
                case "boots" -> 48;
                case "helmet" -> 44;
                case "leggings" -> 40;
                default -> 0;
            };
            if ("hunter".equals(profile.profession)) score += 5;
        }
        // Once a piece has several useful enchantments, move attention to other gear instead
        // of rolling indefinitely on an item whose remaining candidates may be exhausted.
        score -= EnchantmentHelper.getEnchantmentsForCrafting(stack).size() * 22;
        if (stack.getMaxDamage() > 0) {
            int wear = stack.getDamageValue() * 100 / stack.getMaxDamage();
            score -= wear / 10;
        }
        return score;
    }

    private record Target(String slot, String itemId, ItemStack stack) {
    }
}
