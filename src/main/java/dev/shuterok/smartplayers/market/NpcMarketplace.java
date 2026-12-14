package dev.shuterok.smartplayers.market;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.data.AuctionListing;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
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
        if (level.getGameTime() % LISTING_INTERVAL_TICKS != 0L) return;
        for (NpcProfile profile : data.profiles.values()) {
            if (profile.alive) postSurplus(profile, data);
        }
        for (NpcProfile profile : data.profiles.values()) {
            if (!profile.alive) continue;
            buyNeededFood(profile, data);
            buyNeededLogs(profile, data);
            buyNeededToolMaterial(profile, data);
            buyNeededArmorMaterial(profile, data);
        }
    }

    private static void postSurplus(NpcProfile profile, SmartPlayersSavedData data) {
        boolean alreadyHasListing = data.auction.values().stream()
                .anyMatch(listing -> listing.sellerUuid.equals(profile.uuid));
        if (alreadyHasListing) return;

        for (Map.Entry<String, Integer> entry : new ArrayList<>(profile.inventory.entrySet())) {
            String itemId = entry.getKey();
            int amount = entry.getValue();
            if (amount < 8) continue;

            int reserve = reserveFor(profile, itemId, amount);
            int listingCount = Math.min(MAX_LISTING_COUNT, amount - reserve);
            if (listingCount < 4) continue;

            Item item = findItem(itemId);
            if (item == Items.AIR) continue;
            ItemStack stack = new ItemStack(item, listingCount);
            String serialized;
            try {
                serialized = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, stack).getOrThrow().toString();
            } catch (RuntimeException exception) {
                continue;
            }

            long price = Math.max(1L, (long) basePrice(itemId) * listingCount);
            data.createListing(profile.uuid, profile.name, serialized, price);
            profile.takeItem(itemId, listingCount);
            profile.lastAction = "listed " + listingCount + " " + itemId + " on /ah";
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

    static String nextToolIngredient(NpcProfile buyer) {
        if (buyer == null) return "";
        String profession = buyer.profession == null ? "" : buyer.profession;
        if (!List.of("miner", "farmer", "hunter", "lumberjack", "builder", "trader", "wanderer")
                .contains(profession)) return "";
        int currentTier = dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(buyer.equippedTool);
        int required = ("miner".equals(profession) || "lumberjack".equals(profession)
                || "builder".equals(profession) || "trader".equals(profession)
                || "wanderer".equals(profession)) ? 3 : 2;

        return switch (currentTier) {
            case 1 -> {
                if (buyer.countItem("minecraft:diamond") >= required
                        || buyer.countItem("minecraft:iron_ingot") >= required
                        || buyer.countItem("minecraft:cobblestone") >= required) yield "";
                yield "minecraft:cobblestone";
            }
            case 2 -> {
                if (buyer.countItem("minecraft:diamond") >= required
                        || buyer.countItem("minecraft:iron_ingot") >= required) yield "";
                yield "minecraft:iron_ingot";
            }
            case 3 -> buyer.countItem("minecraft:diamond") >= required ? "" : "minecraft:diamond";
            case 4 -> buyer.countItem("minecraft:netherite_ingot") >= 1
                    ? "" : "minecraft:netherite_ingot";
            default -> "";
        };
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
            String current = armorItem(buyer, slot);
            int tier = armorTier(current);
            int required = armorMaterialCount(slot, tier);
            if (required <= 0) continue;

            String[] candidates = switch (tier) {
                case 0 -> new String[]{"minecraft:diamond", "minecraft:iron_ingot", "minecraft:leather"};
                case 1 -> new String[]{"minecraft:diamond", "minecraft:iron_ingot"};
                case 2 -> new String[]{"minecraft:diamond"};
                case 3 -> new String[]{"minecraft:netherite_ingot"};
                default -> new String[0];
            };
            String fallback = candidates.length == 0 ? "" : candidates[candidates.length - 1];
            for (String candidate : candidates) {
                int available = buyer.countItem(candidate);
                if (available >= required) {
                    fallback = "";
                    break;
                }
                if (available > 0) {
                    fallback = candidate;
                    break;
                }
            }
            if (!fallback.isBlank()) return fallback;
        }
        return "";
    }

    static int nextArmorIngredientCount(NpcProfile buyer, String ingredient) {
        if (buyer == null || ingredient == null || ingredient.isBlank()) return 0;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String current = armorItem(buyer, slot);
            int tier = armorTier(current);
            int required = armorMaterialCount(slot, tier);
            if (required <= 0) continue;
            if (isCandidateForTier(ingredient, tier)) {
                return Math.max(0, required - buyer.countItem(ingredient));
            }
        }
        return 0;
    }

    private static boolean isCandidateForTier(String ingredient, int tier) {
        return switch (tier) {
            case 0 -> ingredient.equals("minecraft:diamond") || ingredient.equals("minecraft:iron_ingot")
                    || ingredient.equals("minecraft:leather");
            case 1 -> ingredient.equals("minecraft:diamond") || ingredient.equals("minecraft:iron_ingot");
            case 2 -> ingredient.equals("minecraft:diamond");
            case 3 -> ingredient.equals("minecraft:netherite_ingot");
            default -> false;
        };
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
        return profile.inventory.entrySet().stream()
                .filter(entry -> entry.getKey() != null && entry.getKey().endsWith("_planks"))
                .mapToInt(Map.Entry::getValue)
                .sum();
    }

    static int reserveFor(NpcProfile profile, String itemId, int amount) {
        if (profile == null || itemId == null) return Math.max(2, amount / 2);
        if (isLog(itemId)) {
            if (!profile.homeBuilt) return 9;
            return dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(profile.equippedTool) == 0 ? 2 : 1;
        }
        if (NpcProfile.isFood(itemId)) return profile.hunger <= 40 ? 5 : 3;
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
        if (count <= 0 || count > stack.getCount() || price <= 0L || buyer.coins < price) return false;

        ItemStack remainder = stack.copyWithCount(stack.getCount() - count);
        String remainderData = "";
        if (!remainder.isEmpty()) {
            try {
                remainderData = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, remainder).getOrThrow().toString();
            } catch (RuntimeException exception) {
                // Refuse the purchase if a remainder cannot be safely persisted.
                return false;
            }
        }

        buyer.coins -= price;
        buyer.addItem(itemId, count);
        if (remainder.isEmpty()) {
            data.removeListing(listing.id);
        } else {
            listing.stackData = remainderData;
            listing.price = Math.max(0L, listing.price - price);
            data.changed();
        }
        paySeller(data, listing, price);
        data.changed();
        return true;
    }

    private static void paySeller(SmartPlayersSavedData data, AuctionListing listing, long amount) {
        NpcProfile npcSeller = data.profile(listing.sellerUuid);
        if (npcSeller != null) {
            npcSeller.coins = SmartPlayersSavedData.saturatingAdd(npcSeller.coins, amount, Long.MAX_VALUE / 2L);
            return;
        }
        try {
            data.addBalance(UUID.fromString(listing.sellerUuid), amount);
        } catch (IllegalArgumentException ignored) {
            // Invalid or legacy seller identity: keep the auction transaction safe.
        }
    }

    private static boolean isLog(String itemId) {
        return itemId.endsWith("_log") || itemId.endsWith("_stem");
    }

    private static Item findItem(String itemId) {
        try {
            return BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
        } catch (RuntimeException exception) {
            return Items.AIR;
        }
    }

    private static int basePrice(String itemId) {
        if (isLog(itemId)) return 1;
        if (itemId.endsWith("_planks")) return 1;
        if (itemId.contains("diamond")) return 20;
        if (itemId.contains("emerald")) return 18;
        if (itemId.contains("iron")) return 5;
        if (itemId.contains("gold")) return 8;
        if (itemId.contains("coal")) return 2;
        if (NpcProfile.isFood(itemId)) return 3;
        if (itemId.contains("stone") || itemId.contains("cobblestone")) return 1;
        return 2;
    }
}
