package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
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

        // Keep the correct pickaxe equipped while a saved multi-step armor objective
        // is gathering cobblestone/iron/coal. Without this guard, role-tool crafting
        // would swap the pickaxe out on the next brain tick.
        int strategicPickaxeTier = NpcStrategicPlanner.requiredPickaxeTier(profile);
        if (strategicPickaxeTier > 0) return preparePickaxe(profile, strategicPickaxeTier, true);

        // The enchanting-table chain needs a real mining tool, not the NPC's preferred
        // profession tool. Keep the pickaxe equipped while the committed material task
        // is active; the previous axe/hoe/sword is stored and restored later by role.
        if (NpcRecipeCrafting.needsDiamonds(profile)) {
            if (preparePickaxe(profile, 3)) return true;
            if (!canMineIronOre(profile.equippedTool) && preparePickaxe(profile, 2)) return true;
            if (isPickaxe(profile.equippedTool)) return true;
            if (preparePickaxe(profile, 1)) return true;
        }
        if (NpcRecipeCrafting.needsObsidian(profile)) {
            if (preparePickaxe(profile, 4)) return true;
            if (isPickaxe(profile.equippedTool)) return true;
        }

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
                    && !profile.hasFreeInventorySlot()) return false;
            if (!craftRecipe(profile, material, suffix)) continue;
            returnEquippedTool(profile);
            profile.equippedTool = candidate;
            profile.equippedToolDamage = 0;
            profile.equippedToolData = "";
            profile.lastAction = "crafted " + candidate;
            return true;
        }

        return false;
    }

    /**
     * Temporarily equips the best real sword available for a live hostile encounter.
     * The profession tool is returned intact to personal inventory and is restored
     * naturally once combat ends and craftBestTool runs again.
     */
    public static boolean prepareCombatWeapon(NpcProfile profile) {
        if (profile == null) return false;
        String current = profile.equippedTool == null ? "" : profile.equippedTool;
        boolean currentIsSword = current.endsWith("_sword");
        int currentTier = currentIsSword ? tier(current) : 0;
        int currentDamage = currentIsSword ? Math.max(0, profile.equippedToolDamage) : Integer.MAX_VALUE;

        int bestRichIndex = -1;
        String bestItemId = "";
        String bestStackData = "";
        int bestTier = 0;
        int bestDamage = Integer.MAX_VALUE;

        if (profile.richInventory != null) {
            for (int index = 0; index < profile.richInventory.size(); index++) {
                NpcStoredStack stored = profile.richInventory.get(index);
                if (stored == null || !stored.isValid() || !stored.itemId.endsWith("_sword")) continue;
                int candidateDamage = stored.damage;
                if (stored.stackData != null && !stored.stackData.isBlank()) {
                    ItemStack stack = stored.toItemStack();
                    if (stack.isEmpty()) continue;
                    candidateDamage = stack.getDamageValue();
                }
                int maximumDamage = maxDurability(stored.itemId);
                if (maximumDamage > 0 && candidateDamage >= maximumDamage - 1) continue;
                int candidateTier = tier(stored.itemId);
                if (candidateTier > bestTier
                        || (candidateTier == bestTier && candidateDamage < bestDamage)) {
                    bestRichIndex = index;
                    bestItemId = stored.itemId;
                    bestStackData = stored.stackData;
                    bestTier = candidateTier;
                    bestDamage = candidateDamage;
                }
            }
        }

        String bestSimpleId = "";
        if (profile.inventory != null) {
            for (Map.Entry<String, Integer> entry : profile.inventory.entrySet()) {
                if (entry.getValue() == null || entry.getValue() <= 0
                        || !entry.getKey().endsWith("_sword")) continue;
                int candidateTier = tier(entry.getKey());
                if (candidateTier > bestTier) {
                    bestRichIndex = -1;
                    bestSimpleId = entry.getKey();
                    bestItemId = bestSimpleId;
                    bestStackData = "";
                    bestTier = candidateTier;
                    bestDamage = 0;
                }
            }
        }

        boolean storedWeaponBeatsCurrent = bestTier > currentTier
                || (bestTier == currentTier && bestTier > 0 && bestDamage < currentDamage);
        if (storedWeaponBeatsCurrent) {
            if (!current.isBlank() && !profile.hasFreeInventorySlot()) return false;
            if (bestRichIndex >= 0) {
                NpcStoredStack selected = profile.richInventory.get(bestRichIndex);
                ItemStack stack = selected.toItemStack();
                if (stack.isEmpty()) return false;
                returnEquippedTool(profile);
                profile.richInventory.remove(bestRichIndex);
                profile.equippedTool = selected.itemId;
                profile.equippedToolData = selected.stackData;
                profile.equippedToolDamage = stack.getDamageValue();
            } else {
                if (bestSimpleId.isBlank() || !profile.takeItem(bestSimpleId, 1)) return false;
                returnEquippedTool(profile);
                profile.equippedTool = bestSimpleId;
                profile.equippedToolData = "";
                profile.equippedToolDamage = 0;
            }
            profile.lastAction = "equipped " + profile.equippedTool + " for combat";
            return true;
        }

        if (currentIsSword) return false;
        if (!current.isBlank() && !profile.hasFreeInventorySlot()) return false;

        // Craft only from surplus personal materials, highest tier first. This does
        // not bypass the starter-home reserve or conjure free equipment.
        for (String material : MATERIAL_TIERS) {
            if (!craftRecipe(profile, material, "sword")) continue;
            returnEquippedTool(profile);
            profile.equippedTool = "minecraft:" + material + "_sword";
            profile.equippedToolData = "";
            profile.equippedToolDamage = 0;
            profile.lastAction = "crafted " + profile.equippedTool + " for combat";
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
            int candidateDamage = stored.damage;
            if (stored.stackData != null && !stored.stackData.isBlank()) {
                ItemStack candidate = stored.toItemStack();
                if (candidate.isEmpty()) continue;
                candidateDamage = candidate.getDamageValue();
            }
            if (candidateDamage >= maxDurability(stored.itemId)) continue;
            if (profile.equippedTool != null && !profile.equippedTool.isBlank()
                    && !profile.hasFreeInventorySlot()) return false;

            returnEquippedTool(profile);
            profile.equippedTool = stored.itemId;
            profile.equippedToolDamage = candidateDamage;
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
        return craftRecipe(profile, material, suffix, false);
    }

    private static boolean craftRecipe(NpcProfile profile, String material, String suffix,
                                       boolean allowReservedLogs) {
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
            if (!ensurePlanks(profile, materialCount + 2, allowReservedLogs)) return false;
        } else if (materialId == null || profile.countItem(materialId) < materialCount) {
            return false;
        }

        if (!ensureSticks(profile, sticksNeeded, allowReservedLogs)) return false;

        if ("wooden".equals(material)) {
            if (!takeAnyPlanks(profile, materialCount)) return false;
        } else if (!profile.takeItem(materialId, materialCount)) {
            return false;
        }
        return profile.takeItem("minecraft:stick", sticksNeeded);
    }

    private static boolean ensureSticks(NpcProfile profile, int needed) {
        return ensureSticks(profile, needed, false);
    }

    private static boolean ensureSticks(NpcProfile profile, int needed, boolean allowReservedLogs) {
        if (profile.countItem("minecraft:stick") >= needed) return true;
        int sticksToCraft = needed - profile.countItem("minecraft:stick");
        int planksToCraft = ((sticksToCraft + 3) / 4) * 2;
        if (!ensurePlanks(profile, planksToCraft, allowReservedLogs)) return false;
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

    private static boolean ensurePlanks(NpcProfile profile, int needed, boolean allowReservedLogs) {
        if (profile == null || needed < 0) return false;
        int missingPlanks = Math.max(0, needed - totalPlanks(profile));
        int logsRequired = (missingPlanks + 3) / 4;
        int protectedLogs = 0;
        if (!allowReservedLogs) {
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
            String logId = profile.itemIds().stream()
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
        long count = profile.itemIds().stream()
                .filter(id -> id.endsWith("_planks"))
                .mapToLong(profile::countItem)
                .sum();
        return (int) Math.min(Integer.MAX_VALUE, count);
    }

    private static boolean takeAnyPlanks(NpcProfile profile, int amount) {
        int remaining = amount;
        List<String> planks = new ArrayList<>(profile.itemIds());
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

    /** True only for actual pickaxe item IDs; a diamond axe is not a mining pickaxe. */
    public static boolean isPickaxe(String itemId) {
        return itemId != null && itemId.endsWith("_pickaxe") && tier(itemId) > 0;
    }

    /** Vanilla harvest tier checks for the resources in the autonomous enchanting chain. */
    public static boolean canMineStone(String itemId) {
        return isPickaxe(itemId) && tier(itemId) >= 1;
    }

    public static boolean canMineIronOre(String itemId) {
        return isPickaxe(itemId) && tier(itemId) >= 2;
    }

    public static boolean canMineDiamondOre(String itemId) {
        return isPickaxe(itemId) && tier(itemId) >= 3;
    }

    public static boolean canMineObsidian(String itemId) {
        return isPickaxe(itemId) && tier(itemId) >= 4;
    }

    /** Counts both the equipped tool and component-preserving inventory tools. */
    public static boolean hasPickaxeAtTier(NpcProfile profile, int minimumTier) {
        if (profile == null || minimumTier < 1 || minimumTier > 5) return false;
        if (isPickaxe(profile.equippedTool)
                && tier(profile.equippedTool) >= minimumTier
                && profile.equippedToolDamage < maxDurability(profile.equippedTool)) return true;

        if (profile.richInventory != null) {
            for (NpcStoredStack stored : profile.richInventory) {
                if (stored == null || !stored.isValid() || !isPickaxe(stored.itemId)
                        || tier(stored.itemId) < minimumTier) continue;
                ItemStack stack = stored.toItemStack();
                if (!stack.isEmpty() && (!stack.isDamageableItem()
                        || stack.getDamageValue() < stack.getMaxDamage() - 1)) return true;
            }
        }
        if (profile.inventory != null) {
            for (Map.Entry<String, Integer> entry : profile.inventory.entrySet()) {
                if (entry.getValue() != null && entry.getValue() > 0
                        && isPickaxe(entry.getKey()) && tier(entry.getKey()) >= minimumTier) return true;
            }
        }
        return false;
    }

    /**
     * Temporarily equips the best available pickaxe of the requested tier.
     * It consumes only real recipe materials and preserves the previous tool's
     * damage/components in the NPC inventory.
     */
    public static boolean preparePickaxe(NpcProfile profile, int minimumTier) {
        return preparePickaxe(profile, minimumTier, false);
    }

    private static boolean preparePickaxe(NpcProfile profile, int minimumTier,
                                          boolean allowReservedLogs) {
        if (profile == null || minimumTier < 1 || minimumTier > 5) return false;
        if (isPickaxe(profile.equippedTool)
                && tier(profile.equippedTool) >= minimumTier
                && profile.equippedToolDamage < maxDurability(profile.equippedTool)) return true;

        // Prefer a collected component-bearing ItemStack so enchantments and durability
        // survive a temporary profession-tool swap.
        int bestRichIndex = -1;
        int bestRichTier = 0;
        if (profile.richInventory != null) {
            for (int index = 0; index < profile.richInventory.size(); index++) {
                NpcStoredStack stored = profile.richInventory.get(index);
                if (stored == null || !stored.isValid() || !isPickaxe(stored.itemId)) continue;
                int candidateTier = tier(stored.itemId);
                if (candidateTier < minimumTier || candidateTier <= bestRichTier) continue;
                ItemStack candidate = stored.toItemStack();
                if (candidate.isEmpty() || (candidate.isDamageableItem()
                        && candidate.getDamageValue() >= candidate.getMaxDamage() - 1)) continue;
                bestRichIndex = index;
                bestRichTier = candidateTier;
            }
        }
        if (bestRichIndex >= 0) {
            NpcStoredStack selected = profile.richInventory.remove(bestRichIndex);
            returnEquippedTool(profile);
            profile.equippedTool = selected.itemId;
            profile.equippedToolData = selected.stackData;
            profile.equippedToolDamage = selected.toItemStack().getDamageValue();
            profile.lastAction = "temporarily equipped collected " + selected.itemId
                    + " for the current mining plan";
            return true;
        }

        // Plain inventory pickaxes have no component payload, but are still real tools.
        String bestSimpleId = "";
        int bestSimpleTier = 0;
        if (profile.inventory != null) {
            for (Map.Entry<String, Integer> entry : profile.inventory.entrySet()) {
                String itemId = entry.getKey();
                if (entry.getValue() == null || entry.getValue() <= 0
                        || !isPickaxe(itemId)) continue;
                int candidateTier = tier(itemId);
                if (candidateTier >= minimumTier && candidateTier > bestSimpleTier) {
                    bestSimpleId = itemId;
                    bestSimpleTier = candidateTier;
                }
            }
        }
        if (!bestSimpleId.isBlank() && profile.takeItem(bestSimpleId, 1)) {
            returnEquippedTool(profile);
            profile.equippedTool = bestSimpleId;
            profile.equippedToolData = "";
            profile.equippedToolDamage = 0;
            profile.lastAction = "temporarily equipped collected " + bestSimpleId
                    + " for the current mining plan";
            return true;
        }

        int currentPickaxeTier = isPickaxe(profile.equippedTool) ? tier(profile.equippedTool) : 0;
        for (String material : MATERIAL_TIERS) {
            int candidateTier = tier("minecraft:" + material + "_pickaxe");
            if (candidateTier < minimumTier || candidateTier <= currentPickaxeTier) continue;
            if (profile.equippedTool != null && !profile.equippedTool.isBlank()
                    && !profile.hasFreeInventorySlot()) return false;
            if (!craftRecipe(profile, material, "pickaxe", allowReservedLogs)) continue;

            String candidate = "minecraft:" + material + "_pickaxe";
            returnEquippedTool(profile);
            profile.equippedTool = candidate;
            profile.equippedToolDamage = 0;
            profile.equippedToolData = "";
            profile.lastAction = "crafted " + candidate + " from stored materials for the current mining plan";
            return true;
        }
        return false;
    }
}
