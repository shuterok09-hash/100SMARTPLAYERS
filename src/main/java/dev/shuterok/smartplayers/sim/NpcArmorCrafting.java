package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import net.minecraft.util.RandomSource;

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
        String current = item(profile, slot);
        int currentTier = tier(current);

        for (String material : MATERIALS) {
            String candidate = "minecraft:" + material + "_" + slot;
            if (tier(candidate) <= currentTier) continue;
            int cost = materialCost(slot);
            String ingredient = switch (material) {
                case "diamond" -> "minecraft:diamond";
                case "iron" -> "minecraft:iron_ingot";
                default -> "minecraft:leather";
            };
            if (!profile.takeItem(ingredient, cost)) continue;

            if (!current.isBlank()) profile.addItem(current, 1);
            setItem(profile, slot, candidate);
            setDamage(profile, slot, 0);
            profile.lastAction = "crafted " + candidate;
            return true;
        }

        if (currentTier == 3 && current.contains(":diamond_")
                && profile.takeItem("minecraft:netherite_ingot", 1)) {
            String upgraded = current.replace(":diamond_", ":netherite_");
            int oldMax = maxDurability(current, slot);
            int newMax = maxDurability(upgraded, slot);
            double wear = oldMax <= 0 ? 0.0D : (double) damage(profile, slot) / oldMax;
            setItem(profile, slot, upgraded);
            setDamage(profile, slot, Math.min(newMax - 1, (int) Math.floor(wear * newMax)));
            profile.lastAction = "upgraded to " + upgraded;
            return true;
        }
        return false;
    }

    private static int materialCost(String slot) {
        return switch (slot) {
            case "helmet", "boots" -> 5;
            case "chestplate" -> 8;
            case "leggings" -> 7;
            default -> Integer.MAX_VALUE;
        };
    }

    private static int tier(String itemId) {
        if (itemId == null) return 0;
        if (itemId.contains("netherite_")) return 4;
        if (itemId.contains("diamond_")) return 3;
        if (itemId.contains("iron_")) return 2;
        if (itemId.contains("leather_")) return 1;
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
            profile.lastAction = "broke " + armor;
            return true;
        }
        setDamage(profile, slot, nextDamage);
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
