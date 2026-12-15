package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.sim.NpcBiomeResources;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcResourceLedger;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

/**
 * Persistent, multi-step objectives that outlive the short tasks used to execute them.
 *
 * The first end-to-end progression is an iron armor set. It deliberately delegates
 * harvesting, recipe crafting, real furnace work and armor crafting to the existing
 * production systems instead of inventing duplicate recipes or free materials.
 */
public final class NpcStrategicPlanner {
    public static final String GOAL_IRON_ARMOR = "iron_armor";
    private static final int IRON_ARMOR_PRIORITY = 78;

    private NpcStrategicPlanner() {
    }

    /** Refreshes the persistent objective after inventory/equipment has changed. */
    public static boolean refresh(NpcProfile profile, long now) {
        if (profile == null) return false;
        String before = profile.strategicGoal == null ? "" : profile.strategicGoal;
        boolean eligible = profile.alive && profile.homeBuilt && profile.homeFurnished
                && !profile.virtualHomePending
                && NpcDimensionPolicy.sameDimension(profile.homeDimensionId, profile.dimensionId);
        if (!eligible || NpcArmorCrafting.missingIronIngots(profile) <= 0) {
            profile.strategicGoal = "";
            profile.strategicGoalSinceTick = 0L;
        } else if (before.isBlank() || GOAL_IRON_ARMOR.equals(before)) {
            if (before.isBlank()) profile.strategicGoalSinceTick = Math.max(0L, now);
            profile.strategicGoal = GOAL_IRON_ARMOR;
        }
        return !java.util.Objects.equals(before, profile.strategicGoal);
    }

    public static boolean hasIronArmorGoal(NpcProfile profile) {
        return profile != null && GOAL_IRON_ARMOR.equals(profile.strategicGoal);
    }

    /** Three cobblestone are needed for the first stone pickaxe. */
    public static boolean needsCobblestone(NpcProfile profile) {
        return hasIronArmorGoal(profile)
                && !NpcToolCrafting.hasPickaxeAtTier(profile, 2)
                && profile.countItem("minecraft:cobblestone") < 3;
    }

    /** Logs/planks/sticks needed to make the mining pickaxe for the current stage. */
    public static boolean needsWoodForPickaxe(NpcProfile profile) {
        if (!hasIronArmorGoal(profile) || NpcToolCrafting.hasPickaxeAtTier(profile, 2)) return false;
        int planks = 0;
        if (profile.inventory != null) {
            for (var entry : profile.inventory.entrySet()) {
                if (entry.getKey() != null && entry.getKey().endsWith("_planks")
                        && entry.getValue() != null) planks += Math.max(0, entry.getValue());
            }
        }
        if (profile.richInventory != null) {
            for (var stored : profile.richInventory) {
                if (stored != null && stored.isValid() && stored.itemId.endsWith("_planks")) {
                    planks += stored.count;
                }
            }
        }
        int sticks = profile.countItem("minecraft:stick");
        int availableWood = planks + profile.totalLogs() * 4;
        if (!NpcToolCrafting.hasPickaxeAtTier(profile, 1)) {
            int requiredPlanks = 3 + (sticks < 2 ? 2 : 0);
            return availableWood < requiredPlanks;
        }
        // The stone pickaxe needs two sticks. Vanilla crafts four sticks from two planks,
        // so even one missing stick still requires the full two-plank recipe.
        return profile.countItem("minecraft:cobblestone") >= 3
                && sticks < 2 && availableWood < 2;
    }

    /** True while the planned armor set still needs more raw iron or ingots. */
    public static boolean needsIronOre(ServerLevel level, NpcProfile profile) {
        if (!hasIronArmorGoal(profile)) return false;
        int stillNeeded = NpcArmorCrafting.missingIronIngots(profile)
                - profile.countItem("minecraft:iron_ingot")
                - NpcFurnaceProcessing.pendingRawIronCount(level, profile)
                - NpcFurnaceProcessing.pendingFurnaceIronIngotCount(level, profile);
        return stillNeeded > 0;
    }

    /**
     * Selects the minimum mining tool for the current stage. A wooden pickaxe can
     * collect the cobblestone for a stone pickaxe; stone is sufficient for iron ore.
     */
    public static int requiredPickaxeTier(NpcProfile profile) {
        if (!hasIronArmorGoal(profile)) return 0;
        if (!NpcToolCrafting.hasPickaxeAtTier(profile, 1)) return 1;
        if (!NpcToolCrafting.hasPickaxeAtTier(profile, 2)) {
            return profile.countItem("minecraft:cobblestone") >= 3 ? 2 : 1;
        }
        if (profile.countItem("minecraft:raw_iron") > 0
                || profile.countItem("minecraft:iron_ingot") < NpcArmorCrafting.missingIronIngots(profile)) {
            return 2;
        }
        return 0;
    }

    /** Priority is high enough to finish the committed material chain, but below survival. */
    public static int liveTaskPriority(ServerLevel level, NpcProfile profile) {
        if (!hasIronArmorGoal(profile)) return -1;
        boolean needsAnyMiningTool = needsWoodForPickaxe(profile)
                || !NpcToolCrafting.hasPickaxeAtTier(profile, 1)
                || needsIronOre(level, profile);
        if (needsAnyMiningTool || needsCobblestone(profile)
                || needsIronOre(level, profile)
                || NpcFurnaceProcessing.needsCoalForStoredIron(level, profile)) {
            return IRON_ARMOR_PRIORITY;
        }
        return -1; // Existing smelting task or automatic armor crafting can now advance it.
    }

    /** Off-screen NPCs use the same persistent goal but process materials abstractly. */
    public static int virtualTaskPriority(NpcProfile profile) {
        if (!hasIronArmorGoal(profile)) return -1;
        return NpcArmorCrafting.missingIronIngots(profile) > 0 ? IRON_ARMOR_PRIORITY : -1;
    }

    /**
     * One bounded virtual work action. Every output is charged to the same regional
     * resource ledger used by off-screen harvesting; smelting consumes actual coal.
     */
    public static boolean progressVirtual(SmartPlayersSavedData data, NpcProfile profile,
                                          RandomSource random, long now) {
        if (data == null || profile == null || random == null || !hasIronArmorGoal(profile)) return false;

        if (needsWoodForPickaxe(profile)) {
            String log = NpcBiomeResources.logForBiome(profile.biomeId);
            int amount = Math.min(2, Math.min(profile.inventoryRoomForItem(log),
                    NpcResourceLedger.available(data, profile, "wood", now)));
            if (log.isBlank() || amount <= 0
                    || !NpcResourceLedger.harvest(data, profile, "wood", amount, now)) return false;
            profile.addItem(log, amount);
            profile.lastAction = "gathered logs to craft the required mining pickaxe";
            return true;
        }

        if (needsCobblestone(profile)) {
            if (!NpcToolCrafting.isPickaxe(profile.equippedTool)
                    || NpcToolCrafting.tierOf(profile.equippedTool) < 1) {
                String log = NpcBiomeResources.logForBiome(profile.biomeId);
                int logs = Math.min(2, Math.min(profile.inventoryRoomForItem(log),
                        NpcResourceLedger.available(data, profile, "wood", now)));
                if (log.isBlank() || logs <= 0
                        || !NpcResourceLedger.harvest(data, profile, "wood", logs, now)) return false;
                profile.addItem(log, logs);
                profile.lastAction = "gathered real wood reserves for a mining pickaxe";
                return true;
            }

            int amount = Math.min(2, 3 - profile.countItem("minecraft:cobblestone"));
            if (amount <= 0 || !profile.canAddItem("minecraft:cobblestone", amount)
                    || !NpcResourceLedger.harvest(data, profile, "stone", amount, now)) return false;
            profile.addItem("minecraft:cobblestone", amount);
            NpcToolCrafting.damageTool(profile);
            profile.lastAction = "gathered cobblestone for the iron-armor mining plan";
            return true;
        }

        if (needsIronOre(null, profile)) {
            for (int attempt = 0; attempt < 5; attempt++) {
                String ore = NpcBiomeResources.oreForBiome(profile.biomeId, profile.y, random);
                if (!"minecraft:raw_iron".equals(ore)) continue;
                if (!profile.canAddItem(ore, 1)
                        || !NpcResourceLedger.harvest(data, profile, "ore", 1, now)) return false;
                profile.addItem(ore, 1);
                NpcToolCrafting.damageTool(profile);
                profile.lastAction = "mined raw iron for the planned iron armor set";
                return true;
            }
            return false;
        }

        int pendingRaw = profile.countItem("minecraft:raw_iron");
        if (pendingRaw > 0) {
            if (profile.virtualFurnaceSmeltItemsRemaining <= 0) {
                if (!profile.takeItem("minecraft:coal", 1)
                        && !profile.takeItem("minecraft:charcoal", 1)) {
                    return gatherVirtualCoal(data, profile, random, now);
                }
                profile.virtualFurnaceSmeltItemsRemaining = 8;
            }

            if (profile.takeItem("minecraft:raw_iron", 1)) {
                profile.addItem("minecraft:iron_ingot", 1);
                profile.virtualFurnaceSmeltItemsRemaining =
                        Math.max(0, profile.virtualFurnaceSmeltItemsRemaining - 1);
                profile.lastAction = "smelted raw iron in the off-screen home furnace";
                return true;
            }
        }

        if (NpcFurnaceProcessing.needsCoalForStoredIron(null, profile)) {
            return gatherVirtualCoal(data, profile, random, now);
        }
        return false;
    }

    private static boolean gatherVirtualCoal(SmartPlayersSavedData data, NpcProfile profile,
                                             RandomSource random, long now) {
        for (int attempt = 0; attempt < 6; attempt++) {
            String ore = NpcBiomeResources.oreForBiome(profile.biomeId, profile.y, random);
            if (!"minecraft:coal".equals(ore)) continue;
            if (!profile.canAddItem(ore, 1)
                    || !NpcResourceLedger.harvest(data, profile, "ore", 1, now)) return false;
            profile.addItem(ore, 1);
            NpcToolCrafting.damageTool(profile);
            profile.lastAction = "mined coal to fuel the iron-armor smelting plan";
            return true;
        }
        return false;
    }
}
