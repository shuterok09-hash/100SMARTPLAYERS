package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Inventory-backed survival tool crafting shared by live and off-screen NPCs.
 * All recipes consume stored items; this class never creates free ingredients.
 */
public final class NpcToolCrafting {
    private static final String[] MATERIAL_TIERS = {"diamond", "iron", "stone", "wooden"};

    private NpcToolCrafting() {
    }

    public static boolean craftBestTool(NpcProfile profile) {
        if (profile == null) return false;
        String suffix = preferredToolSuffix(profile.profession);
        if (suffix.isBlank()) return false;

        if (equipBetterStoredTool(profile, suffix)) return true;

        boolean currentMatchesToolRole = profile.equippedTool != null
                && profile.equippedTool.endsWith("_" + suffix);
        int currentTier = currentMatchesToolRole ? tier(profile.equippedTool) : 0;
        if (currentTier >= 5) return false;

        for (String material : MATERIAL_TIERS) {
            String candidate = "minecraft:" + material + "_" + suffix;
            int candidateTier = tier(candidate);
            if (candidateTier <= currentTier) continue;
            if (!profile.equippedTool.isBlank()
                    && profile.totalItems() >= NpcProfile.MAX_INVENTORY_ITEMS) return false;
            if (!craftRecipe(profile, material, suffix)) continue;
            returnEquippedTool(profile);
            profile.equippedTool = candidate;
            profile.equippedToolDamage = 0;
            profile.equippedToolData = "";
            profile.lastAction = "crafted " + candidate;
            return true;
        }

        // Netherite is a smithing upgrade, not a regular crafting recipe.
        if (currentTier == 4 && profile.equippedTool != null && profile.equippedTool.contains(":diamond_")
                && profile.takeItem("minecraft:netherite_ingot", 1)) {
            String upgraded = profile.equippedTool.replace(":diamond_", ":netherite_");
            int oldMax = maxDurability(profile.equippedTool);
            int newMax = maxDurability(upgraded);
            double wear = oldMax <= 0 ? 0.0D : (double) profile.equippedToolDamage / oldMax;
            profile.equippedTool = upgraded;
            profile.equippedToolDamage = Math.min(newMax - 1, (int) Math.floor(wear * newMax));
            profile.equippedToolData = "";
            profile.lastAction = "upgraded to " + upgraded;
            return true;
        }
        return false;
    }

    /** Prefer a collected, genuinely better tool over crafting a duplicate from raw materials. */
    private static boolean equipBetterStoredTool(NpcProfile profile, String preferredSuffix) {
        if (profile.richInventory == null || profile.richInventory.isEmpty()) return false;
        int currentTier = tier(profile.equippedTool);
        for (int index = 0; index < profile.richInventory.size(); index++) {
            NpcStoredStack stored = profile.richInventory.get(index);
            if (stored == null || !stored.isValid() || !stored.itemId.endsWith("_" + preferredSuffix)) continue;
            int candidateTier = tier(stored.itemId);
            boolean currentMatchesToolRole = profile.equippedTool != null
                    && profile.equippedTool.endsWith("_" + preferredSuffix);
            int effectiveCurrentTier = currentMatchesToolRole ? currentTier : 0;
            // Same-tier loot is left alone here; enchantment-aware comparison is part of
            // the dedicated equipment-progression update. Never replace a pristine tool
            // with a merely more-damaged copy of the same tier.
            if (candidateTier <= effectiveCurrentTier) continue;
            ItemStack candidate = stored.toItemStack();
            if (candidate.isEmpty()) continue;
            if (profile.equippedTool != null && !profile.equippedTool.isBlank()
                    && profile.totalItems() >= NpcProfile.MAX_INVENTORY_ITEMS) return false;

            returnEquippedTool(profile);
            profile.equippedTool = stored.itemId;
            profile.equippedToolDamage = candidate.getDamageValue();
            profile.equippedToolData = stored.stackData;
            profile.richInventory.remove(index);
            profile.lastAction = "equipped collected " + stored.itemId;
            return true;
        }
        return false;
    }

    private static void returnEquippedTool(NpcProfile profile) {
        if (profile.equippedTool == null || profile.equippedTool.isBlank()) return;
        if (profile.equippedToolData == null || profile.equippedToolData.isBlank()) {
            // Preserve recipe-crafted tool wear without requiring a registry lookup here.
            if (profile.richInventory == null) profile.richInventory = new ArrayList<>();
            profile.richInventory.add(new NpcStoredStack(
                    profile.equippedTool, 1, "", profile.equippedToolDamage));
            return;
        }
        ItemStack previous = new NpcStoredStack(
                profile.equippedTool, 1, profile.equippedToolData).toItemStack();
        if (!previous.isEmpty()) profile.addStack(previous);
    }

    private static boolean craftRecipe(NpcProfile profile, String material, String suffix) {
        int materialCount = ("pickaxe".equals(suffix) || "axe".equals(suffix)) ? 3 : 2;
        int sticksNeeded = "sword".equals(suffix) ? 1 : 2;
        String materialId = switch (material) {
            case "diamond" -> "minecraft:diamond";
            case "iron" -> "minecraft:iron_ingot";
            case "stone" -> "minecraft:cobblestone";
            case "wooden" -> null;
            default -> null;
        };

        if ("wooden".equals(material)) {
            if (!ensurePlanks(profile, materialCount + 2)) return false;
        } else if (materialId == null || profile.countItem(materialId) < materialCount) {
            return false;
        }

        if (!ensureSticks(profile, sticksNeeded)) return false;

        if ("wooden".equals(material)) {
            if (!takeAnyPlanks(profile, materialCount)) return false;
        } else if (!profile.takeItem(materialId, materialCount)) {
            return false;
        }
        return profile.takeItem("minecraft:stick", sticksNeeded);
    }

    private static boolean ensureSticks(NpcProfile profile, int needed) {
        if (profile.countItem("minecraft:stick") >= needed) return true;
        int sticksToCraft = needed - profile.countItem("minecraft:stick");
        int planksToCraft = ((sticksToCraft + 3) / 4) * 2;
        if (!ensurePlanks(profile, planksToCraft)) return false;
        if (!takeAnyPlanks(profile, planksToCraft)) return false;
        profile.addItem("minecraft:stick", (planksToCraft / 2) * 4);
        return profile.countItem("minecraft:stick") >= needed;
    }

    private static boolean ensurePlanks(NpcProfile profile, int needed) {
        return ensurePlanks(profile, needed, false);
    }

    /**
     * Home furnishing is a committed survival task, so it may consume the wood budget
     * that would otherwise be reserved for a later house upgrade.
     */
    public static boolean preparePlanksForHome(NpcProfile profile, int needed) {
        return profile != null && ensurePlanks(profile, needed, true);
    }

    private static boolean ensurePlanks(NpcProfile profile, int needed, boolean forHome) {
        if (profile == null || needed < 0) return false;
        int missingPlanks = Math.max(0, needed - totalPlanks(profile));
        int logsRequired = (missingPlanks + 3) / 4;
        int protectedLogs = 0;
        if (!forHome) {
            if (!profile.homeBuilt) {
                protectedLogs = 14; // Full starter hut budget, not the old nine-log partial reserve.
            } else {
                int houseReserve = NpcHouseBuilder.requiredLogsForNextTier(profile);
                protectedLogs = houseReserve > 0
                        ? houseReserve : NpcSettlementBuilder.requiredLogsForNext(profile);
            }
            // Tool recipes may use only true surplus above the next committed building budget.
            if (profile.totalLogs() - protectedLogs < logsRequired) return false;
        }

        while (totalPlanks(profile) < needed) {
            String logId = profile.inventory.keySet().stream()
                    .filter(NpcToolCrafting::isLog)
                    .filter(id -> profile.countItem(id) > 0)
                    .findFirst().orElse(null);
            if (logId == null || !profile.takeItem(logId, 1)) return false;
            profile.addItem(planksForLog(logId), 4);
        }
        return totalPlanks(profile) >= needed;
    }

    /** Crafts one inventory-backed pair of shears from two iron ingots when needed. */
    public static boolean ensureShears(NpcProfile profile) {
        if (profile == null) return false;
        if (profile.countItem("minecraft:shears") > 0) return true;
        if (!profile.takeItem("minecraft:iron_ingot", 2)) return false;
        profile.addItem("minecraft:shears", 1);
        profile.shearsDamage = 0;
        profile.lastAction = "crafted shears for sheep wool";
        return true;
    }

    private static int totalPlanks(NpcProfile profile) {
        long count = profile.inventory.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getKey().endsWith("_planks"))
                .mapToLong(Map.Entry::getValue)
                .sum();
        return (int) Math.min(Integer.MAX_VALUE, count);
    }

    private static boolean takeAnyPlanks(NpcProfile profile, int amount) {
        int remaining = amount;
        List<String> planks = new ArrayList<>(profile.inventory.keySet());
        for (String itemId : planks) {
            if (!itemId.endsWith("_planks")) continue;
            int take = Math.min(remaining, profile.countItem(itemId));
            if (take > 0) profile.takeItem(itemId, take);
            remaining -= take;
            if (remaining == 0) return true;
        }
        return false;
    }

    private static boolean isLog(String itemId) {
        return itemId.endsWith("_log") || itemId.endsWith("_stem") || itemId.endsWith("_hyphae");
    }

    private static String planksForLog(String logId) {
        int separator = logId.indexOf(':');
        String namespace = separator >= 0 ? logId.substring(0, separator + 1) : "minecraft:";
        String path = separator >= 0 ? logId.substring(separator + 1) : logId;
        if (path.startsWith("stripped_")) path = path.substring("stripped_".length());
        if (path.endsWith("_log")) path = path.substring(0, path.length() - 4);
        else if (path.endsWith("_stem")) path = path.substring(0, path.length() - 5);
        else if (path.endsWith("_hyphae")) path = path.substring(0, path.length() - 7);
        return namespace + path + "_planks";
    }

    private static String preferredToolSuffix(String profession) {
        return switch (profession == null ? "" : profession) {
            case "miner" -> "pickaxe";
            case "farmer" -> "hoe";
            case "hunter" -> "sword";
            case "lumberjack", "builder", "trader", "wanderer" -> "axe";
            default -> "";
        };
    }

    private static int tier(String itemId) {
        if (itemId == null) return 0;
        if (itemId.contains("netherite_")) return 5;
        if (itemId.contains("diamond_")) return 4;
        if (itemId.contains("iron_")) return 3;
        if (itemId.contains("stone_")) return 2;
        if (itemId.contains("wooden_")) return 1;
        return 0;
    }

    public static int maxDurability(String itemId) {
        if (itemId == null) return 0;
        if (itemId.contains("netherite_")) return 2031;
        if (itemId.contains("diamond_")) return 1561;
        if (itemId.contains("iron_")) return 250;
        if (itemId.contains("stone_")) return 131;
        if (itemId.contains("wooden_")) return 59;
        return 0;
    }

    /** Applies one point of durability loss and returns true when the tool broke. */
    public static boolean damageTool(NpcProfile profile) {
        if (profile == null || profile.equippedTool == null || profile.equippedTool.isBlank()) return false;
        int maximum = maxDurability(profile.equippedTool);
        if (profile.equippedToolData != null && !profile.equippedToolData.isBlank()) {
            ItemStack stack = new NpcStoredStack(profile.equippedTool, 1,
                    profile.equippedToolData).toItemStack();
            if (!stack.isEmpty() && stack.getMaxDamage() > 0) maximum = stack.getMaxDamage();
        }
        if (maximum <= 0) return false;
        profile.equippedToolDamage = Math.min(maximum, profile.equippedToolDamage + 1);
        if (profile.equippedToolDamage < maximum) {
            if (profile.equippedToolData != null && !profile.equippedToolData.isBlank()) {
                ItemStack stack = new NpcStoredStack(profile.equippedTool, 1,
                        profile.equippedToolData).toItemStack();
                if (!stack.isEmpty()) {
                    stack.setDamageValue(Math.min(stack.getMaxDamage() - 1, profile.equippedToolDamage));
                    profile.equippedToolData = NpcStoredStack.encodeSingle(stack);
                }
            }
            return false;
        }

        String broken = profile.equippedTool;
        profile.equippedTool = "";
        profile.equippedToolData = "";
        profile.equippedToolDamage = 0;
        profile.lastAction = "broke " + broken;
        return true;
    }

    public static int tierOf(String itemId) {
        return tier(itemId);
    }
}
