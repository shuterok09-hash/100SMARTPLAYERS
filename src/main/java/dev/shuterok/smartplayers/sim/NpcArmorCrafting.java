package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.ArrayList;
import java.util.List;

/** Inventory-backed armor crafting, protection and durability for NPCs. */
public final class NpcArmorCrafting {
    private static final String[] MATERIALS = {"diamond", "iron", "leather"};

    private NpcArmorCrafting() {
    }

    public static boolean craftBestArmor(NpcProfile profile) {
        if (profile == null) return false;
        boolean changed = false;
        changed |= upgradeSlot(profile, "helmet");
        changed |= upgradeSlot(profile, "chestplate");
        changed |= upgradeSlot(profile, "leggings");
        changed |= upgradeSlot(profile, "boots");
        return changed;
    }

    private static boolean upgradeSlot(NpcProfile profile, String slot) {
        if (equipBetterStoredArmor(profile, slot)) return true;
        String current = item(profile, slot);
        int currentTier = tier(current);

        for (String material : MATERIALS) {
            String candidate = "minecraft:" + material + "_" + slot;
            if (tier(candidate) <= currentTier) continue;
            boolean hasComponents = !data(profile, slot).isBlank();
            ItemStack currentStack = hasComponents ? equippedStack(profile, slot) : ItemStack.EMPTY;
            if (!current.isBlank() && (hasComponents
                    ? currentStack.isEmpty() || !profile.canAddStack(currentStack)
                    : !profile.canAddItem(current, 1))) return false;
            int cost = materialCost(slot);
            String ingredient = switch (material) {
                case "diamond" -> "minecraft:diamond";
                case "iron" -> "minecraft:iron_ingot";
                default -> "minecraft:leather";
            };
            if (!profile.takeItem(ingredient, cost)) continue;

            if (!current.isBlank()) {
                int returned = hasComponents ? profile.addStack(currentStack) : addPlainArmor(profile, current);
                if (returned != 1) {
                    profile.addItem(ingredient, cost);
                    return false;
                }
            }
            setItem(profile, slot, candidate);
            setDamage(profile, slot, 0);
            setData(profile, slot, "");
            profile.lastAction = "crafted " + candidate;
            return true;
        }

        return false;
    }

    /** Equip a superior collected armor piece with its original components and wear. */
    private static boolean equipBetterStoredArmor(NpcProfile profile, String slot) {
        if (profile.richInventory == null || profile.richInventory.isEmpty()) return false;
        String currentId = item(profile, slot);
        int currentTier = tier(currentId);
        boolean currentHasComponents = !data(profile, slot).isBlank();
        ItemStack currentStack = currentId.isBlank() || !currentHasComponents
                ? ItemStack.EMPTY : equippedStack(profile, slot);
        for (int index = 0; index < profile.richInventory.size(); index++) {
            NpcStoredStack stored = profile.richInventory.get(index);
            if (stored == null || !stored.isValid() || !stored.itemId.endsWith("_" + slot)) continue;
            if (tier(stored.itemId) <= currentTier) continue;
            ItemStack candidate = stored.toItemStack();
            if (candidate.isEmpty()) continue;
            if (!currentId.isBlank() && (currentHasComponents
                    ? currentStack.isEmpty() || !profile.canAddStack(currentStack)
                    : !profile.canAddItem(currentId, 1))) return false;
            if (!currentId.isBlank()) {
                int returned = currentHasComponents ? profile.addStack(currentStack) : addPlainArmor(profile, currentId);
                if (returned != 1) return false;
            }

            setItem(profile, slot, stored.itemId);
            setDamage(profile, slot, candidate.getDamageValue());
            setData(profile, slot, stored.stackData);
            profile.richInventory.remove(index);
            profile.lastAction = "equipped collected " + stored.itemId;
            return true;
        }
        return false;
    }

    private static int addPlainArmor(NpcProfile profile, String itemId) {
        if (profile == null || itemId == null || itemId.isBlank() || !profile.canAddItem(itemId, 1)) return 0;
        int before = profile.countItem(itemId);
        profile.addItem(itemId, 1);
        return profile.countItem(itemId) - before;
    }

    /** Rebuilds the worn item from its full codec payload, falling back to legacy fields. */
    public static ItemStack equippedStack(NpcProfile profile, String slot) {
        return equippedStack(profile, slot, null);
    }

    public static ItemStack equippedStack(NpcProfile profile, String slot,
                                          HolderLookup.Provider registries) {
        if (profile == null) return ItemStack.EMPTY;
        String itemId = item(profile, slot);
        if (itemId == null || itemId.isBlank()) return ItemStack.EMPTY;
        String payload = data(profile, slot);
        int damage = damage(profile, slot);
        if (payload != null && !payload.isBlank()) {
            ItemStack decoded = new NpcStoredStack(itemId, 1, payload, damage).toItemStack(registries);
            if (!decoded.isEmpty()) return decoded;
        }
        try {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
            if (item == Items.AIR) return ItemStack.EMPTY;
            ItemStack result = new ItemStack(item);
            if (result.getMaxDamage() > 0) {
                result.setDamageValue(Math.min(result.getMaxDamage() - 1, Math.max(0, damage)));
            }
            return result;
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }

    public static String data(NpcProfile profile, String slot) {
        return switch (slot) {
            case "helmet" -> profile.helmetData;
            case "chestplate" -> profile.chestplateData;
            case "leggings" -> profile.leggingsData;
            case "boots" -> profile.bootsData;
            default -> "";
        };
    }

    public static void setData(NpcProfile profile, String slot, String payload) {
        String safe = payload == null ? "" : payload;
        switch (slot) {
            case "helmet" -> profile.helmetData = safe;
            case "chestplate" -> profile.chestplateData = safe;
            case "leggings" -> profile.leggingsData = safe;
            case "boots" -> profile.bootsData = safe;
            default -> { }
        }
    }

    private static void applyWear(NpcProfile profile, String slot, int nextDamage) {
        setDamage(profile, slot, nextDamage);
        String payload = data(profile, slot);
        // Plain legacy/recipe armor needs only its integer damage field; avoid touching
        // registry-backed ItemStack codecs in lightweight simulation and unit-test paths.
        if (payload == null || payload.isBlank()) return;
        ItemStack stack = equippedStack(profile, slot);
        if (stack.isEmpty() || stack.getMaxDamage() <= 0) return;
        stack.setDamageValue(Math.min(stack.getMaxDamage() - 1, Math.max(0, nextDamage)));
        setData(profile, slot, NpcStoredStack.encodeSingle(stack));
    }

    private static int materialCost(String slot) {
        return switch (slot) {
            case "helmet" -> 5;
            case "chestplate" -> 8;
            case "leggings" -> 7;
            case "boots" -> 4;
            default -> Integer.MAX_VALUE;
        };
    }

    private static int tier(String itemId) {
        if (itemId == null) return 0;
        if (itemId.contains("netherite_")) return 4;
        if (itemId.contains("diamond_")) return 3;
        if (itemId.contains("iron_")) return 2;
        if (itemId.contains("leather_") || itemId.contains("golden_")
                || itemId.contains("chainmail_")) return 1;
        return 0;
    }

    public static int maxDurability(String itemId) {
        if (itemId == null) return 0;
        if (itemId.contains("netherite_")) return durabilityForSlot(itemId, 37);
        if (itemId.contains("diamond_")) return durabilityForSlot(itemId, 33);
        if (itemId.contains("iron_")) return durabilityForSlot(itemId, 15);
        if (itemId.contains("leather_")) return durabilityForSlot(itemId, 5);
        return 0;
    }

    private static int durabilityForSlot(String itemId, int multiplier) {
        if (itemId.endsWith("_helmet")) return 11 * multiplier;
        if (itemId.endsWith("_chestplate")) return 16 * multiplier;
        if (itemId.endsWith("_leggings")) return 15 * multiplier;
        if (itemId.endsWith("_boots")) return 13 * multiplier;
        return 0;
    }

    public static int maxDurability(String itemId, String slot) {
        return maxDurability(itemId);
    }

    public static int armorPoints(NpcProfile profile) {
        if (profile == null) return 0;
        return points(profile.helmet, 1, 2, 3)
                + points(profile.chestplate, 3, 6, 8)
                + points(profile.leggings, 2, 5, 6)
                + points(profile.boots, 1, 2, 3);
    }

    private static int points(String item, int leather, int iron, int diamond) {
        int tier = tier(item);
        if (tier == 1) return leather;
        if (tier == 2) return iron;
        if (tier >= 3) return diamond;
        return 0;
    }

    /** All worn armor pieces lose one durability point for a successful armor-reduced hit. */
    public static boolean damageAllPieces(NpcProfile profile) {
        if (profile == null) return false;
        boolean brokeAny = false;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String armor = item(profile, slot);
            if (armor.isBlank()) continue;
            int nextDamage = damage(profile, slot) + 1;
            if (nextDamage >= maxDurability(armor, slot)) {
                setItem(profile, slot, "");
                setDamage(profile, slot, 0);
                setData(profile, slot, "");
                profile.lastAction = "broke " + armor;
                brokeAny = true;
            } else {
                applyWear(profile, slot, nextDamage);
            }
        }
        return brokeAny;
    }

    /**
     * Server-aware armor wear respects each piece's real Unbreaking enchantment and preserves
     * every component in the saved ItemStack payload.
     */
    public static boolean damageAllPieces(NpcProfile profile, ServerLevel level) {
        if (profile == null || level == null) return false;
        boolean brokeAny = false;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String itemId = item(profile, slot);
            if (itemId == null || itemId.isBlank()) continue;
            ItemStack stack = equippedStack(profile, slot, level.registryAccess());
            if (stack.isEmpty() || stack.getMaxDamage() <= 0) continue;
            int adjustedDamage = EnchantmentHelper.processDurabilityChange(level, stack, 1);
            int nextDamage = stack.getDamageValue() + Math.max(0, adjustedDamage);
            if (nextDamage >= stack.getMaxDamage()) {
                setItem(profile, slot, "");
                setDamage(profile, slot, 0);
                setData(profile, slot, "");
                profile.lastAction = "broke " + itemId;
                brokeAny = true;
            } else {
                stack.setDamageValue(nextDamage);
                setDamage(profile, slot, nextDamage);
                setData(profile, slot, NpcStoredStack.encodeSingle(stack, level.registryAccess()));
            }
        }
        return brokeAny;
    }

    /**
     * Enchantment protection points for abstract encounters. This mirrors vanilla's EEPF
     * weights: Protection 1, specialized Protection 2, capped at 20 points (80%).
     */
    public static int protectionEnchantmentPoints(NpcProfile profile, ServerLevel level,
                                                  String damageKind) {
        if (profile == null || level == null) return 0;
        int points = 0;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            ItemStack stack = equippedStack(profile, slot, level.registryAccess());
            if (stack.isEmpty()) continue;
            try {
                var enchants = EnchantmentHelper.getEnchantmentsForCrafting(stack);
                points += enchants.getLevel(level.registryAccess()
                        .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROTECTION));
                if ("fire".equals(damageKind)) {
                    points += 2 * enchants.getLevel(level.registryAccess()
                            .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.FIRE_PROTECTION));
                } else if ("blast".equals(damageKind)) {
                    points += 2 * enchants.getLevel(level.registryAccess()
                            .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.BLAST_PROTECTION));
                } else if ("projectile".equals(damageKind)) {
                    points += 2 * enchants.getLevel(level.registryAccess()
                            .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.PROJECTILE_PROTECTION));
                }
            } catch (RuntimeException ignored) {
                // Older saves can contain payloads whose registry entry no longer exists.
            }
        }
        return Math.max(0, Math.min(20, points));
    }

    /** Effective armor formula used by the off-screen combat simulator. */
    public static double effectiveArmorPoints(NpcProfile profile, double incomingDamage) {
        double armor = armorPoints(profile);
        double toughness = armorToughness(profile);
        if (armor <= 0.0D) return 0.0D;
        double effective = Math.max(armor / 5.0D,
                armor - incomingDamage / (2.0D + toughness / 4.0D));
        return Math.min(20.0D, effective);
    }

    public static double armorToughness(NpcProfile profile) {
        if (profile == null) return 0.0D;
        double result = 0.0D;
        for (String item : new String[]{profile.helmet, profile.chestplate, profile.leggings, profile.boots}) {
            if (item == null) continue;
            if (item.contains("netherite_")) result += 0.75D;
            else if (item.contains("diamond_")) result += 0.5D;
        }
        return result;
    }

    /** Applies a small wear amount to one random equipped armor piece. */
    public static boolean damageRandomPiece(NpcProfile profile, RandomSource random) {
        if (profile == null || random == null) return false;
        List<String> slots = new ArrayList<>();
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            if (!item(profile, slot).isBlank()) slots.add(slot);
        }
        if (slots.isEmpty()) return false;
        String slot = slots.get(random.nextInt(slots.size()));
        String armor = item(profile, slot);
        int nextDamage = damage(profile, slot) + 1;
        if (nextDamage >= maxDurability(armor, slot)) {
            setItem(profile, slot, "");
            setDamage(profile, slot, 0);
            setData(profile, slot, "");
            profile.lastAction = "broke " + armor;
            return true;
        }
        applyWear(profile, slot, nextDamage);
        return false;
    }

    public static String item(NpcProfile profile, String slot) {
        return switch (slot) {
            case "helmet" -> profile.helmet;
            case "chestplate" -> profile.chestplate;
            case "leggings" -> profile.leggings;
            case "boots" -> profile.boots;
            default -> "";
        };
    }

    public static int damage(NpcProfile profile, String slot) {
        return switch (slot) {
            case "helmet" -> profile.helmetDamage;
            case "chestplate" -> profile.chestplateDamage;
            case "leggings" -> profile.leggingsDamage;
            case "boots" -> profile.bootsDamage;
            default -> 0;
        };
    }

    public static void setItem(NpcProfile profile, String slot, String itemId) {
        String next = itemId == null ? "" : itemId;
        if (!next.equals(item(profile, slot))) setData(profile, slot, "");
        switch (slot) {
            case "helmet" -> profile.helmet = itemId == null ? "" : itemId;
            case "chestplate" -> profile.chestplate = itemId == null ? "" : itemId;
            case "leggings" -> profile.leggings = itemId == null ? "" : itemId;
            case "boots" -> profile.boots = itemId == null ? "" : itemId;
            default -> { }
        }
    }

    public static void setDamage(NpcProfile profile, String slot, int damage) {
        switch (slot) {
            case "helmet" -> profile.helmetDamage = Math.max(0, damage);
            case "chestplate" -> profile.chestplateDamage = Math.max(0, damage);
            case "leggings" -> profile.leggingsDamage = Math.max(0, damage);
            case "boots" -> profile.bootsDamage = Math.max(0, damage);
            default -> { }
        }
    }
}
