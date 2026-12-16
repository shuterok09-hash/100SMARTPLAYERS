package dev.shuterok.smartplayers.market;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.data.AuctionListing;
import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcItemPickupPolicy;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcExperienceProgression;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class NpcMarketplace {
    private static final int LISTING_INTERVAL_TICKS = 1200;
    private static final int MAX_LISTING_COUNT = 32;

    private NpcMarketplace() {
    }

    public static void tick(ServerLevel level, SmartPlayersSavedData data) {
        long now = level.getGameTime();
        NpcMarketEconomy.expireListings(level, data, now);
        if (now % LISTING_INTERVAL_TICKS != 0L) return;

        for (NpcProfile profile : data.profiles.values()) {
            if (!profile.alive) continue;
            NpcMarketDemand.updateFinancialPlan(profile, now);
            recordDemandForProfile(profile, data, now);
            postSurplus(profile, data, now);
        }
        for (NpcProfile profile : data.profiles.values()) {
            if (!profile.alive) continue;
            buyNeededFood(profile, data);
            buyNeededLogs(profile, data);
            buyNeededToolMaterial(profile, data);
            buyNeededArmorMaterial(profile, data);
            buyNeededEnchantingMaterials(profile, data);
            buyUnderpricedUsefulGoods(profile, data, now);
        }
        NpcSettlementEconomy.tick(level, data, now);
    }

    private static void recordDemandForProfile(NpcProfile profile, SmartPlayersSavedData data, long now) {
        for (String itemId : List.of(
                "minecraft:wheat_seeds", "minecraft:carrot", "minecraft:potato",
                "minecraft:bone_meal", "minecraft:oak_sapling", "minecraft:spruce_sapling",
                "minecraft:torch", "minecraft:coal", "minecraft:arrow", "minecraft:bow",
                "minecraft:string", "minecraft:leather", "minecraft:flint", "minecraft:feather",
                "minecraft:iron_ingot", "minecraft:gold_ingot", "minecraft:diamond",
                "minecraft:emerald", "minecraft:lapis_lazuli", "minecraft:obsidian",
                "minecraft:bookshelf", "minecraft:netherite_ingot", "minecraft:cobblestone",
                "minecraft:stone_bricks", "minecraft:glass", "minecraft:oak_log",
                "minecraft:oak_planks", "minecraft:bread", "minecraft:cooked_beef")) {
            int wanted = NpcMarketDemand.wantedQuantity(profile, itemId);
            if (wanted > 0) NpcMarketEconomy.recordDemand(data, itemId, wanted, now);
        }
    }

    private static void postSurplus(NpcProfile profile, SmartPlayersSavedData data, long now) {
        boolean alreadyHasListing = data.auction.values().stream()
                .anyMatch(listing -> listing.sellerUuid.equals(profile.uuid));
        if (alreadyHasListing) return;

        List<Map.Entry<String, Integer>> candidates = new ArrayList<>(profile.inventory.entrySet());
        candidates.sort(Comparator.comparingInt(entry -> -listingPriority(entry.getKey())));
        for (Map.Entry<String, Integer> entry : candidates) {
            String itemId = entry.getKey();
            int amount = entry.getValue();
            int listingCount = listingCountFor(profile, itemId, amount);
            if (listingCount <= 0) continue;

            Item item = findItem(itemId);
            if (item == Items.AIR) continue;
            ItemStack stack = new ItemStack(item, listingCount);
            String serialized;
            try {
                serialized = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, stack).getOrThrow().toString();
            } catch (RuntimeException exception) {
                continue;
            }

            long unitPrice = NpcMarketEconomy.referencePrice(data, itemId, basePrice(itemId), now);
            long price = Math.max(1L, unitPrice * listingCount);
            long fee = NpcMarketEconomy.listingFee(price);
            if (profile.coins < fee) continue;
            long id = data.createListing(profile.uuid, profile.name, serialized, price,
                    now, NpcMarketEconomy.LISTING_LIFETIME_TICKS, profile.clanId, fee);
            if (id < 0L || !profile.takeItem(itemId, listingCount)) {
                if (id >= 0L) data.removeListing(id);
                continue;
            }
            profile.coins -= fee;
            NpcMarketEconomy.recordSupply(data, itemId, listingCount, now);
            profile.lastAction = "listed " + listingCount + " " + itemId
                    + " on /ah; market fee " + fee + " coins";
            data.changed();
            return;
        }
    }

    private static List<AuctionListing> cheapestListings(SmartPlayersSavedData data, String buyerUuid) {
        return data.auction.values().stream()
                .filter(listing -> !listing.sellerUuid.equals(buyerUuid))
                .sorted(Comparator.comparingLong(listing -> listing.price))
                .toList();
    }

    private static ItemStack parseStack(AuctionListing listing) {
        try {
            return ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(listing.stackData)).getOrThrow();
        } catch (RuntimeException exception) {
            return ItemStack.EMPTY;
        }
    }

    private static void buyNeededLogs(NpcProfile buyer, SmartPlayersSavedData data) {
        int toolTier = dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(buyer.equippedTool);
        boolean hasCraftingWood = buyer.countItem("minecraft:stick") >= 2
                || totalPlanks(buyer) >= 2 || buyer.totalLogs() >= 1;
        int desiredLogs = buyer.homeBuilt
                ? (toolTier == 0 ? 2 : (toolTier < 5 && !hasCraftingWood ? 1 : 0))
                : 9;
        if (desiredLogs <= buyer.totalLogs() || buyer.coins <= 5L) return;

        for (AuctionListing listing : cheapestListings(data, buyer.uuid)) {
            ItemStack stack = parseStack(listing);
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (!isLog(itemId)) continue;

            int needed = desiredLogs - buyer.totalLogs();
            int count = Math.min(needed, stack.getCount());
            if (count <= 0) continue;
            // Do not create a free remainder when a seller listed a whole stack for fewer coins than items.
            if (listing.price < stack.getCount() && count < stack.getCount()) count = stack.getCount();
            long price = AuctionPricing.priceForQuantity(listing.price, stack.getCount(), count);
            if (buyer.coins < price) continue;

            if (!completeNpcPurchase(buyer, listing, stack, itemId, count, price, data)) return;
            buyer.lastAction = "bought " + count + " " + itemId + " on /ah";
            return;
        }
    }

    private static void buyNeededFood(NpcProfile buyer, SmartPlayersSavedData data) {
        if (buyer.hunger > 55 || buyer.totalFood() >= 3 || buyer.coins <= 1L) return;

        for (AuctionListing listing : cheapestListings(data, buyer.uuid)) {
            ItemStack stack = parseStack(listing);
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (!NpcProfile.isFood(itemId)) continue;

            int needed = 3 - buyer.totalFood();
            int count = Math.min(needed, stack.getCount());
            if (count <= 0) continue;
            // Do not create a free remainder when a seller listed a whole stack for fewer coins than items.
            if (listing.price < stack.getCount() && count < stack.getCount()) count = stack.getCount();
            long price = AuctionPricing.priceForQuantity(listing.price, stack.getCount(), count);
            if (buyer.coins < price) continue;

            if (!completeNpcPurchase(buyer, listing, stack, itemId, count, price, data)) return;
            buyer.lastAction = "bought food " + itemId + " on /ah";
            return;
        }
    }

    private static void buyNeededToolMaterial(NpcProfile buyer, SmartPlayersSavedData data) {
        if (buyer.coins <= 5L) return;
        String ingredient = nextToolIngredient(buyer);
        if (ingredient.isBlank()) return;
        int required = "minecraft:netherite_ingot".equals(ingredient) ? 1
                : ("miner".equals(buyer.profession) || "lumberjack".equals(buyer.profession)
                || "builder".equals(buyer.profession) || "trader".equals(buyer.profession)
                || "wanderer".equals(buyer.profession)) ? 3 : 2;
        int missing = required - buyer.countItem(ingredient);
        if (missing > 0) buyIngredient(buyer, data, ingredient, missing, "tool upgrade");
    }

    public static String nextToolIngredient(NpcProfile buyer) {
        if (buyer == null) return "";
        String profession = buyer.profession == null ? "" : buyer.profession;
        if (!List.of("miner", "farmer", "hunter", "lumberjack", "builder", "trader", "wanderer")
                .contains(profession)) return "";
        int currentTier = dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(buyer.equippedTool);
        int required = ("miner".equals(profession) || "lumberjack".equals(profession)
                || "builder".equals(profession) || "trader".equals(profession)
                || "wanderer".equals(profession)) ? 3 : 2;
        String[] candidates = switch (currentTier) {
            case 1 -> new String[]{"minecraft:diamond", "minecraft:iron_ingot", "minecraft:cobblestone"};
            case 2 -> new String[]{"minecraft:diamond", "minecraft:iron_ingot"};
            case 3 -> new String[]{"minecraft:diamond"};
            case 4 -> new String[]{"minecraft:netherite_ingot"};
            default -> new String[0];
        };
        if (currentTier == 4) required = 1;

        // If any recipe in the crafting priority is already affordable, let the crafter use it first.
        for (String candidate : candidates) {
            if (buyer.countItem(candidate) >= required) return "";
        }
        // Complete the highest-tier partially stocked recipe before buying a lower-tier material.
        for (String candidate : candidates) {
            if (buyer.countItem(candidate) > 0) return candidate;
        }
        return candidates.length == 0 ? "" : candidates[candidates.length - 1];
    }

    /**
     * NPCs behave like bargain-aware server players: they compare offers with a
     * reference value, consider their own progression needs, and keep a cash reserve.
     * This is deliberately separate from automatic recipe purchases so a useful
     * underpriced diamond is not ignored merely because a stone recipe is next.
     */
    public static void buyUnderpricedUsefulGoods(NpcProfile buyer, SmartPlayersSavedData data) {
        buyUnderpricedUsefulGoods(buyer, data, buyer == null ? 0L : buyer.lastSimTick);
    }

    public static void buyUnderpricedUsefulGoods(NpcProfile buyer, SmartPlayersSavedData data, long now) {
        if (buyer == null || !buyer.alive) return;
        long spendable = NpcMarketDemand.spendableBudget(buyer);
        if (spendable <= 0L) return;

        for (AuctionListing listing : cheapestListings(data, buyer.uuid)) {
            ItemStack stack = parseStack(listing);
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            int wanted = NpcMarketDemand.wantedQuantity(buyer, itemId);
            if (wanted <= 0) continue;
            int marketUnitPrice = (int) Math.min(Integer.MAX_VALUE,
                    NpcMarketEconomy.referencePrice(data, itemId, basePrice(itemId), now));
            if (!NpcMarketDemand.isBargain(listing.price, stack.getCount(), marketUnitPrice)) continue;

            int count = Math.min(wanted, stack.getCount());
            // If a whole stack costs less than its item count, partial rounding would leave
            // a zero-priced remainder. Buy the complete lot or leave it untouched.
            if (listing.price < stack.getCount() && count < stack.getCount()) count = stack.getCount();
            long price = AuctionPricing.priceForQuantity(listing.price, stack.getCount(), count);
            if (price <= 0L || price > spendable) continue;
            if (!completeNpcPurchase(buyer, listing, stack, itemId, count, price, data)) return;

            buyer.lastAction = "bought discounted " + itemId + " on /ah";
            return;
        }
    }

    private static void buyNeededEnchantingMaterials(NpcProfile buyer, SmartPlayersSavedData data) {
        if (buyer == null || buyer.coins <= 5L) return;

        if ("enchanting_hall".equals(NpcSettlementBuilder.nextDesiredFacilityId(buyer))) {
            String[][] supplies = {
                    {"minecraft:bookshelf", "15"},
                    {"minecraft:enchanting_table", "1"},
                    {"minecraft:diamond", "2"},
                    {"minecraft:obsidian", "4"}
            };
            for (String[] supply : supplies) {
                int missing = Math.max(0, Integer.parseInt(supply[1]) - buyer.countItem(supply[0]));
                if (missing > 0) {
                    buyIngredient(buyer, data, supply[0], missing, "enchanting hall");
                    return;
                }
            }
            return;
        }

        if (NpcSettlementBuilder.hasBuiltFacility(buyer, "enchanting_hall")
                && NpcExperienceProgression.level(buyer) >= 30
                && NpcEnchantingProgression.hasEnchantableEquipment(buyer)) {
            int missingLapis = Math.max(0, 3 - buyer.countItem("minecraft:lapis_lazuli"));
            if (missingLapis > 0) {
                buyIngredient(buyer, data, "minecraft:lapis_lazuli", missingLapis, "enchanting");
            }
        }
    }

    private static void buyNeededArmorMaterial(NpcProfile buyer, SmartPlayersSavedData data) {
        if (buyer.coins <= 5L) return;
        String ingredient = nextArmorIngredient(buyer);
        if (ingredient.isBlank()) return;
        int missing = nextArmorIngredientCount(buyer, ingredient);
        if (missing > 0) buyIngredient(buyer, data, ingredient, missing, "armor upgrade");
    }

    static String nextArmorIngredient(NpcProfile buyer) {
        if (buyer == null) return "";
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String ingredient = selectedArmorIngredient(buyer, slot);
            if (!ingredient.isBlank()) return ingredient;
        }
        return "";
    }

    static int nextArmorIngredientCount(NpcProfile buyer, String ingredient) {
        if (buyer == null || ingredient == null || ingredient.isBlank()) return 0;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            if (!ingredient.equals(selectedArmorIngredient(buyer, slot))) continue;
            int tier = armorTier(armorItem(buyer, slot));
            return Math.max(0, armorMaterialCount(slot, tier) - buyer.countItem(ingredient));
        }
        return 0;
    }

    private static String selectedArmorIngredient(NpcProfile buyer, String slot) {
        String current = armorItem(buyer, slot);
        int tier = armorTier(current);
        int required = armorMaterialCount(slot, tier);
        if (required <= 0) return "";

        String[] candidates = switch (tier) {
            case 0 -> new String[]{"minecraft:diamond", "minecraft:iron_ingot", "minecraft:leather"};
            case 1 -> new String[]{"minecraft:diamond", "minecraft:iron_ingot"};
            case 2 -> new String[]{"minecraft:diamond"};
            case 3 -> new String[]{"minecraft:netherite_ingot"};
            default -> new String[0];
        };
        // Any complete recipe is better than buying more of a partially stocked higher tier.
        for (String candidate : candidates) {
            if (buyer.countItem(candidate) >= required) return "";
        }
        for (String candidate : candidates) {
            if (buyer.countItem(candidate) > 0) return candidate;
        }
        return candidates.length == 0 ? "" : candidates[candidates.length - 1];
    }

    private static int armorMaterialCount(String slot, int tier) {
        if (tier >= 3) return tier == 3 ? 1 : 0;
        return switch (slot) {
            case "helmet" -> 5;
            case "chestplate" -> 8;
            case "leggings" -> 7;
            case "boots" -> 4;
            default -> 0;
        };
    }

    private static String armorItem(NpcProfile buyer, String slot) {
        return switch (slot) {
            case "helmet" -> buyer.helmet;
            case "chestplate" -> buyer.chestplate;
            case "leggings" -> buyer.leggings;
            case "boots" -> buyer.boots;
            default -> "";
        };
    }

    private static int armorTier(String itemId) {
        if (itemId == null || itemId.isBlank()) return 0;
        if (itemId.contains("netherite_")) return 4;
        if (itemId.contains("diamond_")) return 3;
        if (itemId.contains("iron_")) return 2;
        if (itemId.contains("leather_")) return 1;
        return 0;
    }

    private static void buyIngredient(NpcProfile buyer, SmartPlayersSavedData data,
                                      String ingredient, int needed, String purpose) {
        for (AuctionListing listing : cheapestListings(data, buyer.uuid)) {
            ItemStack stack = parseStack(listing);
            if (stack.isEmpty()) continue;
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (!ingredient.equals(itemId)) continue;

            int count = Math.min(needed, stack.getCount());
            if (count <= 0) continue;
            if (listing.price < stack.getCount() && count < stack.getCount()) count = stack.getCount();
            long price = AuctionPricing.priceForQuantity(listing.price, stack.getCount(), count);
            if (buyer.coins < price + 5L) continue;

            if (!completeNpcPurchase(buyer, listing, stack, itemId, count, price, data)) return;
            buyer.lastAction = "bought " + itemId + " for " + purpose;
            return;
        }
    }

    private static int totalPlanks(NpcProfile profile) {
        return profile.itemIds().stream().filter(id -> id.endsWith("_planks"))
                .mapToInt(profile::countItem).sum();
    }

    /**
     * Returns zero for items that do not belong on the NPC market. Low-demand blocks
     * need a full meaningful stack; useful supplies and rare materials have lower floors.
     */
    public static int listingCountFor(NpcProfile profile, String itemId, int amount) {
        if (amount <= 0) return 0;
        int minimum = minimumLotSize(itemId);
        if (minimum <= 0) return 0;
        int surplus = amount - reserveFor(profile, itemId, amount);
        if (surplus < minimum) return 0;
        // Rare progression materials leave the economy in deliberate one-item lots;
        // repeatedly list the next surplus on later market ticks instead of flooding the AH.
        if (itemId.contains("diamond") || itemId.contains("emerald")
                || itemId.contains("netherite") || itemId.contains("ancient_debris")) {
            return Math.min(1, surplus);
        }
        return Math.min(MAX_LISTING_COUNT, surplus);
    }

    static int minimumLotSize(String itemId) {
        if (itemId == null || itemId.isBlank()) return 0;
        if (itemId.contains("diamond") || itemId.contains("emerald")
                || itemId.contains("netherite") || itemId.contains("ancient_debris")) return 1;
        if (itemId.endsWith("_pickaxe") || itemId.endsWith("_axe") || itemId.endsWith("_sword")
                || itemId.endsWith("_shovel") || itemId.endsWith("_hoe")
                || itemId.endsWith("_helmet") || itemId.endsWith("_chestplate")
                || itemId.endsWith("_leggings") || itemId.endsWith("_boots")) return 1;
        if (itemId.endsWith("_wool")) return 3;
        if (itemId.equals("minecraft:bookshelf") || itemId.equals("minecraft:obsidian")
                || itemId.equals("minecraft:lapis_lazuli")
                || itemId.equals("minecraft:enchanting_table")) return 1;
        if (itemId.endsWith("_log") || itemId.endsWith("_stem") || itemId.endsWith("_hyphae")
                || itemId.endsWith("_planks")) return 16;
        if (NpcProfile.isFood(itemId)) return 16;
        if (itemId.endsWith(":iron_ingot") || itemId.endsWith(":gold_ingot")
                || itemId.endsWith(":copper_ingot") || itemId.endsWith(":raw_iron")
                || itemId.endsWith(":raw_gold") || itemId.endsWith(":raw_copper")) return 8;
        if (itemId.endsWith(":coal") || itemId.endsWith(":charcoal")) return 16;
        if (itemId.endsWith(":gravel") || itemId.endsWith(":kelp")
                || itemId.endsWith(":sand") || itemId.endsWith(":clay_ball")) return 32;
        if (itemId.endsWith(":stone") || itemId.endsWith(":cobblestone")
                || itemId.endsWith(":deepslate") || itemId.endsWith(":stone_bricks")
                || itemId.endsWith(":deepslate_bricks")) return 32;
        return 0;
    }

    private static int listingPriority(String itemId) {
        int minimum = minimumLotSize(itemId);
        if (minimum == 0) return 0;
        if (itemId.contains("diamond") || itemId.contains("emerald")
                || itemId.contains("netherite") || itemId.contains("ancient_debris")) return 100;
        if (itemId.endsWith("_pickaxe") || itemId.endsWith("_axe") || itemId.endsWith("_sword")
                || itemId.endsWith("_helmet") || itemId.endsWith("_chestplate")
                || itemId.endsWith("_leggings") || itemId.endsWith("_boots")) return 90;
        if (NpcProfile.isFood(itemId) || itemId.endsWith(":iron_ingot")
                || itemId.endsWith(":coal")) return 80;
        if (itemId.endsWith("_wool")) return 74;
        if (itemId.endsWith("_log") || itemId.endsWith("_planks")) return 75;
        if (minimum >= 32) return 20;
        return 55;
    }

    static int reserveFor(NpcProfile profile, String itemId, int amount) {
        if (profile == null || itemId == null) return Math.max(2, amount / 2);
        if (isLog(itemId)) {
            int houseReserve = NpcHouseBuilder.requiredLogsForNextTier(profile);
            int facilityReserve = dev.shuterok.smartplayers.sim.NpcSettlementBuilder.requiredLogsForNext(profile);
            int survivalReserve = !profile.homeBuilt ? 14
                    : dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(profile.equippedTool) == 0 ? 2 : 1;
            return Math.max(Math.max(houseReserve, facilityReserve), survivalReserve);
        }
        if (isHouseStone(itemId)) {
            int houseRequired = NpcHouseBuilder.requiredStoneForNextTier(profile);
            int facilityRequired = dev.shuterok.smartplayers.sim.NpcSettlementBuilder.requiredStoneForNext(profile);
            int required = Math.max(houseRequired, facilityRequired);
            int alreadyHeldElsewhere = Math.max(0,
                    NpcHouseBuilder.totalStone(profile) - profile.countItem(itemId));
            int survivalReserve = "minecraft:cobblestone".equals(itemId)
                    && "miner".equals(profile.profession)
                    && dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(profile.equippedTool) == 1
                    ? 3 : 2;
            return Math.max(survivalReserve, required - alreadyHeldElsewhere);
        }
        if (itemId.endsWith("_wool")) {
            return itemId.equals(NpcHomeFurnishing.neededWoolItemId(profile))
                    ? Math.max(0, 3 - profile.countItem(itemId)) : 0;
        }
        if (NpcProfile.isFood(itemId)) return profile.hunger <= 40 ? 5 : 3;
        if ("enchanting_hall".equals(dev.shuterok.smartplayers.sim.NpcSettlementBuilder.nextDesiredFacilityId(profile))) {
            if (itemId.equals("minecraft:bookshelf")) return 15;
            if (itemId.equals("minecraft:enchanting_table")) return 1;
            if (itemId.equals("minecraft:diamond")) return 2;
            if (itemId.equals("minecraft:obsidian")) return 4;
            if (itemId.equals("minecraft:lapis_lazuli")) return 0;
        }
        if ("minecraft:lapis_lazuli".equals(itemId)) {
            return dev.shuterok.smartplayers.sim.NpcSettlementBuilder.hasBuiltFacility(profile, "enchanting_hall")
                    && dev.shuterok.smartplayers.sim.NpcExperienceProgression.level(profile) >= 30
                    && dev.shuterok.smartplayers.sim.NpcEnchantingProgression.hasEnchantableEquipment(profile)
                    ? Math.max(0, 3 - profile.countItem(itemId)) : 0;
        }
        if ("farmer".equals(profile.profession) && itemId.endsWith("_seeds")) return 24;
        if (itemId.equals("minecraft:stick")) return 2;
        if (itemId.endsWith("_planks")) {
            return dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(profile.equippedTool) == 0 ? 5 : 2;
        }
        if (itemId.equals("minecraft:cobblestone")) {
            return "miner".equals(profile.profession)
                    && dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(profile.equippedTool) == 1 ? 3 : 2;
        }
        if (itemId.equals("minecraft:iron_ingot")) return 8;
        if (itemId.equals("minecraft:diamond")) return 4;
        if (itemId.equals("minecraft:leather")) return 8;
        if (itemId.equals("minecraft:netherite_ingot")) return 1;
        return Math.max(2, amount / 2);
    }

    private static boolean completeNpcPurchase(NpcProfile buyer, AuctionListing listing,
                                               ItemStack stack, String itemId, int count,
                                               long price, SmartPlayersSavedData data) {
        if (buyer == null || listing == null || stack == null
                || count <= 0 || count > stack.getCount() || price <= 0L || buyer.coins < price
                || !buyer.canAddItem(itemId, count)) return false;

        ItemStack remainder = stack.copyWithCount(stack.getCount() - count);
        String remainderData = "";
        if (!remainder.isEmpty()) {
            try {
                remainderData = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, remainder).getOrThrow().toString();
            } catch (RuntimeException exception) {
                return false;
            }
        }

        int before = buyer.countItem(itemId);
        long oldBalance = buyer.coins;
        buyer.coins -= price;
        buyer.addItem(itemId, count);
        int accepted = buyer.countItem(itemId) - before;
        if (accepted != count) {
            buyer.takeItem(itemId, Math.max(0, accepted));
            buyer.coins = oldBalance;
            return false;
        }

        if (remainder.isEmpty()) {
            data.removeListing(listing.id);
        } else {
            listing.stackData = remainderData;
            listing.price = Math.max(1L, listing.price - price);
            data.changed();
        }
        paySeller(data, listing, price);
        NpcMarketEconomy.recordTrade(data, itemId, count, Math.max(buyer.lastSimTick, listing.createdAtTick));
        data.addMailboxMessage(buyer.uuid, "Покупка на /ah: " + count + "x " + itemId
                + " за " + price + " coins (лот #" + listing.id + ").");
        if (data.profile(listing.sellerUuid) == null) {
            data.addMailboxMessage(listing.sellerUuid, "Продан лот #" + listing.id + ": "
                    + count + "x " + itemId + "; начислено " + NpcMarketEconomy.sellerProceeds(price) + " coins.");
        }
        data.changed();
        return true;
    }

    private static void paySeller(SmartPlayersSavedData data, AuctionListing listing, long amount) {
        long fee = NpcMarketEconomy.transactionFee(amount);
        long proceeds = Math.max(0L, amount - fee);
        NpcProfile npcSeller = data.profile(listing.sellerUuid);
        if (npcSeller != null) {
            data.addNpcCoins(npcSeller.uuid, proceeds);
            NpcClan clan = listing.sellerClanId == null || listing.sellerClanId.isBlank()
                    ? data.clans.get(npcSeller.clanId) : data.clans.get(listing.sellerClanId);
            if (clan != null && fee > 0L) {
                clan.treasury = SmartPlayersSavedData.saturatingAdd(
                        clan.treasury, fee / 3L, Long.MAX_VALUE / 2L);
            }
            return;
        }
        try {
            UUID sellerId = UUID.fromString(listing.sellerUuid);
            data.addBalance(sellerId, proceeds);
        } catch (IllegalArgumentException ignored) {
            // Invalid or legacy seller identity: keep the auction transaction safe.
        }
        NpcClan clan = listing.sellerClanId == null || listing.sellerClanId.isBlank()
                ? null : data.clans.get(listing.sellerClanId);
        if (clan != null && fee > 0L) {
            clan.treasury = SmartPlayersSavedData.saturatingAdd(
                    clan.treasury, fee / 3L, Long.MAX_VALUE / 2L);
        }
    }

    private static boolean isHouseStone(String itemId) {
        return "minecraft:stone".equals(itemId)
                || "minecraft:cobblestone".equals(itemId)
                || "minecraft:deepslate".equals(itemId)
                || "minecraft:stone_bricks".equals(itemId)
                || "minecraft:deepslate_bricks".equals(itemId);
    }

    private static boolean isLog(String itemId) {
        return itemId.endsWith("_log") || itemId.endsWith("_stem") || itemId.endsWith("_hyphae");
    }

    private static Item findItem(String itemId) {
        try {
            return BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
        } catch (RuntimeException exception) {
            return Items.AIR;
        }
    }

    static int basePrice(String itemId) {
        if (itemId.contains("ancient_debris")) return 60;
        if (itemId.contains("netherite")) return 80;
        if (isLog(itemId)) return 1;
        if (itemId.endsWith("_planks")) return 1;
        if (itemId.contains("diamond")) return 20;
        if (itemId.contains("emerald")) return 18;
        if (itemId.contains("iron")) return 5;
        if (itemId.contains("gold")) return 8;
        if (itemId.contains("coal")) return 2;
        if (itemId.equals("minecraft:bookshelf")) return 4;
        if (itemId.equals("minecraft:obsidian")) return 8;
        if (itemId.equals("minecraft:lapis_lazuli")) return 3;
        if (itemId.equals("minecraft:enchanting_table")) return 20;
        if (NpcProfile.isFood(itemId)) return 3;
        if (itemId.contains("stone") || itemId.contains("cobblestone")) return 1;
        return 2;
    }
}
