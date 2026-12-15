package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcItemPickupPolicy;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;

/** Profession-aware needs, personal budgets and savings goals for the NPC economy. */
public final class NpcMarketDemand {
    private NpcMarketDemand() {
    }

    public static void updateFinancialPlan(NpcProfile profile, long now) {
        if (profile == null || now < 0L || now < profile.economicPlanUpdatedTick
                || (profile.economicPlanUpdatedTick > 0L
                    && now - profile.economicPlanUpdatedTick < 24_000L)) return;

        String goal;
        long target;
        if (!profile.homeBuilt) {
            goal = "starter_home";
            target = (long) NpcHouseBuilder.requiredLogsForNextTier(profile)
                    + NpcHouseBuilder.requiredStoneForNextTier(profile);
            target += Math.max(0, 3 - NpcHomeFurnishing.woolCount(profile));
        } else {
            String facility = NpcSettlementBuilder.nextDesiredFacilityId(profile);
            if (!facility.isBlank()) {
                goal = "facility:" + facility;
                target = (long) NpcSettlementBuilder.requiredLogsForNext(profile)
                        + NpcSettlementBuilder.requiredStoneForNext(profile);
                if ("enchanting_hall".equals(facility)) {
                    target += Math.max(0, 15 - profile.countItem("minecraft:bookshelf")) * 4L;
                    target += Math.max(0, 1 - profile.countItem("minecraft:enchanting_table")) * 20L;
                    target += Math.max(0, 2 - profile.countItem("minecraft:diamond")) * 20L;
                    target += Math.max(0, 4 - profile.countItem("minecraft:obsidian")) * 8L;
                }
            } else if (needsGearProgression(profile)) {
                goal = "equipment_progression";
                target = 20L;
            } else if ("miner".equals(profile.profession) || "hunter".equals(profile.profession)) {
                goal = "nether_expedition";
                target = 18L;
            } else {
                goal = "trade_capital";
                target = 12L;
            }
        }

        profile.economicGoal = goal;
        profile.economicGoalTargetCoins = Math.max(0L, Math.min(1_000_000L, target));
        // The reserve protects a modest part of the savings goal from impulse purchases.
        // Goal materials and survival needs can still consume the full balance above 5 coins.
        profile.economicReserveCoins = Math.max(5L,
                Math.min(profile.economicGoalTargetCoins, Math.max(5L, profile.coins / 3L)));
        profile.economicPlanUpdatedTick = now;
    }

    private static boolean needsGearProgression(NpcProfile profile) {
        return NpcToolCrafting.tierOf(profile.equippedTool) < 4
                || profile.helmet == null || profile.helmet.isBlank()
                || profile.chestplate == null || profile.chestplate.isBlank()
                || profile.leggings == null || profile.leggings.isBlank()
                || profile.boots == null || profile.boots.isBlank();
    }

    public static int wantedQuantity(NpcProfile buyer, String itemId) {
        if (buyer == null || itemId == null || itemId.isBlank()) return 0;
        String profession = buyer.profession == null ? "wanderer" : buyer.profession;
        String neededWool = NpcHomeFurnishing.neededWoolItemId(buyer);
        if (itemId.endsWith("_wool")) {
            return itemId.equals(neededWool) ? Math.max(0, 3 - buyer.countItem(itemId)) : 0;
        }

        if ("minecraft:diamond".equals(itemId)) {
            int hallNeed = "enchanting_hall".equals(NpcSettlementBuilder.nextDesiredFacilityId(buyer))
                    ? Math.max(0, 2 - buyer.countItem(itemId)) : 0;
            int toolTier = NpcToolCrafting.tierOf(buyer.equippedTool);
            int toolNeed = toolTier < 4 && "miner".equals(profession)
                    ? Math.max(0, 3 - buyer.countItem(itemId)) : 0;
            int armorNeed = "minecraft:diamond".equals(NpcMarketplace.nextArmorIngredient(buyer))
                    ? NpcMarketplace.nextArmorIngredientCount(buyer, itemId) : 0;
            return Math.max(hallNeed, Math.max(toolNeed, armorNeed));
        }
        if ("minecraft:bookshelf".equals(itemId)
                || "minecraft:enchanting_table".equals(itemId)
                || "minecraft:obsidian".equals(itemId)) {
            if (!"enchanting_hall".equals(NpcSettlementBuilder.nextDesiredFacilityId(buyer))) return 0;
            int required = "minecraft:bookshelf".equals(itemId) ? 15
                    : "minecraft:enchanting_table".equals(itemId) ? 1 : 4;
            return Math.max(0, required - buyer.countItem(itemId));
        }
        if ("minecraft:lapis_lazuli".equals(itemId)) {
            return NpcSettlementBuilder.hasBuiltFacility(buyer, "enchanting_hall")
                    && NpcExperienceProgression.level(buyer) >= 30
                    && NpcEnchantingProgression.hasEnchantableEquipment(buyer)
                    ? Math.max(0, 3 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:netherite_ingot".equals(itemId)) {
            boolean toolUpgrade = NpcToolCrafting.tierOf(buyer.equippedTool) == 4;
            boolean armorUpgrade = "minecraft:netherite_ingot".equals(
                    NpcMarketplace.nextArmorIngredient(buyer));
            return toolUpgrade || armorUpgrade ? Math.max(0, 1 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:iron_ingot".equals(itemId)) {
            boolean toolUpgrade = "minecraft:iron_ingot".equals(NpcMarketplace.nextToolIngredient(buyer));
            boolean armorUpgrade = "minecraft:iron_ingot".equals(NpcMarketplace.nextArmorIngredient(buyer));
            if (!toolUpgrade && !armorUpgrade) return 0;
            int toolNeed = toolUpgrade ? Math.max(0, 3 - buyer.countItem(itemId)) : 0;
            int armorNeed = armorUpgrade
                    ? NpcMarketplace.nextArmorIngredientCount(buyer, itemId) : 0;
            return Math.max(toolNeed, armorNeed);
        }
        if ("minecraft:emerald".equals(itemId)) {
            return "trader".equals(profession) ? Math.max(0, 4 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:gold_ingot".equals(itemId)) {
            int piglinKit = "miner".equals(profession) || "trader".equals(profession) ? 4 : 0;
            return Math.max(0, piglinKit - buyer.countItem(itemId));
        }
        if (NpcProfile.isFood(itemId)) {
            int reserve = "farmer".equals(profession) || "hunter".equals(profession) ? 6 : 3;
            return buyer.hunger < 90 ? Math.max(0, reserve - buyer.totalFood()) : 0;
        }

        // Profession-specific working supplies. These goods are consumed by existing
        // tools, production and combat systems rather than bought as decorative stock.
        if ("minecraft:torch".equals(itemId) || "minecraft:coal".equals(itemId)) {
            int reserve = "miner".equals(profession) || "builder".equals(profession) ? 16 : 8;
            return Math.max(0, reserve - buyer.countItem(itemId));
        }
        if ("minecraft:arrow".equals(itemId)) {
            return "hunter".equals(profession) || "guard".equals(profession)
                    ? Math.max(0, 32 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:bow".equals(itemId)) {
            return ("hunter".equals(profession) || "guard".equals(profession))
                    && buyer.countItem(itemId) == 0 ? 1 : 0;
        }
        if ("minecraft:wheat".equals(itemId)) {
            return NpcSettlementBuilder.hasBuiltFacility(buyer, "stable")
                    ? Math.max(0, 8 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:string".equals(itemId)) {
            return "hunter".equals(profession) || "trader".equals(profession)
                    ? Math.max(0, 6 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:feather".equals(itemId) || "minecraft:flint".equals(itemId)) {
            return "hunter".equals(profession)
                    ? Math.max(0, 12 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:leather".equals(itemId)) {
            return "hunter".equals(profession) || "builder".equals(profession)
                    ? Math.max(0, 8 - buyer.countItem(itemId)) : 0;
        }
        if (itemId.endsWith("_sapling")) {
            return "lumberjack".equals(profession) || "farmer".equals(profession)
                    ? Math.max(0, 8 - buyer.countItem(itemId)) : 0;
        }
        if (itemId.endsWith("_seeds")) {
            return "farmer".equals(profession) ? Math.max(0, 24 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:bone_meal".equals(itemId)) {
            return "farmer".equals(profession) ? Math.max(0, 12 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:cobblestone".equals(itemId)) {
            return "minecraft:cobblestone".equals(NpcMarketplace.nextToolIngredient(buyer))
                    ? Math.max(0, 3 - buyer.countItem(itemId))
                    : ("builder".equals(profession) ? Math.max(0, 64 - buyer.countItem(itemId)) : 0);
        }
        if (("minecraft:glass".equals(itemId) || "minecraft:glass_pane".equals(itemId))
                && "builder".equals(profession)) {
            return Math.max(0, 32 - buyer.countItem(itemId));
        }
        if (itemId.endsWith("_planks")) {
            return ("builder".equals(profession) || "lumberjack".equals(profession))
                    ? Math.max(0, 64 - buyer.countItem(itemId)) : 0;
        }
        return 0;
    }

    public static boolean canStore(int currentItems, int quantity) {
        return quantity > 0
                && (long) Math.max(0, currentItems) + quantity <= NpcItemPickupPolicy.INVENTORY_CAPACITY;
    }

    /** Personal budget protects survival and part of the active financial goal. */
    public static long spendableBudget(NpcProfile buyer) {
        if (buyer == null) return 0L;
        long floor = Math.max(5L, Math.min(buyer.economicReserveCoins,
                Math.max(5L, buyer.economicGoalTargetCoins / 2L)));
        if (buyer.coins <= floor) return 0L;
        return Math.min(buyer.coins - floor, Math.max(1L, buyer.coins / 3L));
    }

    public static long spendableBudget(long coins) {
        if (coins <= 5L) return 0L;
        return Math.min(coins - 5L, Math.max(1L, coins / 3L));
    }

    public static boolean isBargain(long totalPrice, int quantity, int fairUnitPrice) {
        if (totalPrice <= 0L || quantity <= 0 || fairUnitPrice <= 0) return false;
        long referenceValue = (long) fairUnitPrice * quantity;
        long discountCeiling = Math.max(1L, referenceValue / 2L);
        return totalPrice <= discountCeiling;
    }
}
