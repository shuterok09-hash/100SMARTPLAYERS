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
        String suffix = switch (buyer.profession == null ? "" : buyer.profession) {
            case "miner" -> "pickaxe";
            case "farmer" -> "hoe";
            case "hunter" -> "sword";
            case "lumberjack", "builder", "trader", "wanderer" -> "axe";
            default -> "";
        };
        if (suffix.isBlank()) return;

        int currentTier = dev.shuterok.smartplayers.sim.NpcToolCrafting.tierOf(buyer.equippedTool);
        String ingredient = switch (currentTier) {
            case 1 -> "minecraft:cobblestone";
            case 2 -> "minecraft:iron_ingot";
            case 3 -> "minecraft:diamond";
            case 4 -> "minecraft:netherite_ingot";
            default -> "";
        };
        if (ingredient.isBlank()) return;

        int required = ("pickaxe".equals(suffix) || "axe".equals(suffix)) ? 3 : 2;
        if (currentTier == 4) required = 1;
        int missing = required - buyer.countItem(ingredient);
        if (missing > 0) buyIngredient(buyer, data, ingredient, missing, "tool upgrade");
    }

    private static void buyNeededArmorMaterial(NpcProfile buyer, SmartPlayersSavedData data) {
        if (buyer.coins <= 5L) return;
        for (String slot : new String[]{"helmet", "chestplate", "leggings", "boots"}) {
            String current = switch (slot) {
                case "helmet" -> buyer.helmet;
                case "chestplate" -> buyer.chestplate;
                case "leggings" -> buyer.leggings;
                default -> buyer.boots;
            };
            int tier = armorTier(current);
            String ingredient = switch (tier) {
                case 0 -> "minecraft:leather";
                case 1 -> "minecraft:iron_ingot";
                case 2 -> "minecraft:diamond";
                case 3 -> "minecraft:netherite_ingot";
                default -> "";
            };
            if (ingredient.isBlank()) continue;

            int required = switch (slot) {
                case "helmet" -> 5;
                case "chestplate" -> 8;
                case "leggings" -> 7;
                case "boots" -> 4;
                default -> 0;
            };
            if (tier == 3) required = 1;
            int missing = required - buyer.countItem(ingredient);
            if (missing > 0) {
                buyIngredient(buyer, data, ingredient, missing, "armor upgrade");
                return;
            }
        }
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
