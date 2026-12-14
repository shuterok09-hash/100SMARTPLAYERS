package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcItemPickupPolicy;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;

/** Need-driven market demand shared by virtual survival buyers. */
public final class NpcMarketDemand {
    private NpcMarketDemand() {
    }

    /**
     * Quantity a buyer can productively use in its current progression.
     * Zero means the item is not currently useful to this NPC.
     */
    public static int wantedQuantity(NpcProfile buyer, String itemId) {
        if (buyer == null || itemId == null || itemId.isBlank()) return 0;

        String neededWool = NpcHomeFurnishing.neededWoolItemId(buyer);
        if (itemId.endsWith("_wool")) {
            return itemId.equals(neededWool)
                    ? Math.max(0, 3 - buyer.countItem(itemId)) : 0;
        }

        if ("minecraft:diamond".equals(itemId)) {
            int hallNeed = "enchanting_hall".equals(NpcSettlementBuilder.nextDesiredFacilityId(buyer))
                    ? Math.max(0, 2 - buyer.countItem(itemId)) : 0;
            int toolTier = NpcToolCrafting.tierOf(buyer.equippedTool);
            int toolNeed = toolTier < 4 && "miner".equals(buyer.profession)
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
            return "trader".equals(buyer.profession)
                    ? Math.max(0, 4 - buyer.countItem(itemId)) : 0;
        }
        if ("minecraft:gold_ingot".equals(itemId)) {
            return "trader".equals(buyer.profession)
                    ? Math.max(0, 4 - buyer.countItem(itemId)) : 0;
        }
        if (NpcProfile.isFood(itemId)) {
            return buyer.hunger < 80
                    ? Math.max(0, 3 - buyer.totalFood()) : 0;
        }
        if ("minecraft:cobblestone".equals(itemId)) {
            return "minecraft:cobblestone".equals(NpcMarketplace.nextToolIngredient(buyer))
                    ? Math.max(0, 3 - buyer.countItem(itemId)) : 0;
        }
        return 0;
    }

    /** Whether the profile inventory can accept the entire purchase atomically. */
    public static boolean canStore(int currentItems, int quantity) {
        return quantity > 0
                && (long) Math.max(0, currentItems) + quantity <= NpcItemPickupPolicy.INVENTORY_CAPACITY;
    }

    /** Keep a fixed survival reserve and never spend more than one third of the wallet per cycle. */
    public static long spendableBudget(long coins) {
        if (coins <= 5L) return 0L;
        return Math.min(coins - 5L, Math.max(1L, coins / 3L));
    }

    /** A listing must be at least 50% below the reference value to trigger a bargain buy. */
    public static boolean isBargain(long totalPrice, int quantity, int fairUnitPrice) {
        if (totalPrice <= 0L || quantity <= 0 || fairUnitPrice <= 0) return false;
        long referenceValue = (long) fairUnitPrice * quantity;
        long discountCeiling = Math.max(1L, referenceValue / 2L);
        return totalPrice <= discountCeiling;
    }
}
