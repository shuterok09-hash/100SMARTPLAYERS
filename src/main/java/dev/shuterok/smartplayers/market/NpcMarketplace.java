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
            if (profile.alive) buyNeededLogs(profile, data);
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

            int reserve = (!profile.homeBuilt && isLog(itemId)) ? 9 : Math.max(2, amount / 2);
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

    private static void buyNeededLogs(NpcProfile buyer, SmartPlayersSavedData data) {
        if (buyer.homeBuilt || buyer.totalLogs() >= 9 || buyer.coins <= 0L) return;

        List<AuctionListing> listings = data.auction.values().stream()
                .filter(listing -> !listing.sellerUuid.equals(buyer.uuid))
                .sorted(Comparator.comparingLong(listing -> listing.price))
                .toList();

        for (AuctionListing listing : listings) {
            ItemStack stack;
            try {
                stack = ItemStack.CODEC.parse(JsonOps.INSTANCE, JsonParser.parseString(listing.stackData)).getOrThrow();
            } catch (RuntimeException exception) {
                continue;
            }
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            if (!isLog(itemId)) continue;

            int needed = 9 - buyer.totalLogs();
            int count = Math.min(needed, stack.getCount());
            if (count <= 0) continue;
            long price = Math.max(1L, (listing.price * count) / stack.getCount());
            if (buyer.coins < price) continue;

            buyer.coins -= price;
            buyer.addItem(itemId, count);
            if (count == stack.getCount()) {
                data.removeListing(listing.id);
            } else {
                ItemStack remainder = stack.copyWithCount(stack.getCount() - count);
                try {
                    listing.stackData = ItemStack.CODEC.encodeStart(JsonOps.INSTANCE, remainder).getOrThrow().toString();
                    listing.price = Math.max(1L, listing.price - price);
                    data.changed();
                } catch (RuntimeException exception) {
                    // A broken remainder is removed rather than leaving a duplicated or paid-for item behind.
                    data.removeListing(listing.id);
                }
            }
            paySeller(data, listing, price);
            buyer.lastAction = "bought " + count + " " + itemId + " on /ah";
            data.changed();
            return;
        }
    }

    private static void paySeller(SmartPlayersSavedData data, AuctionListing listing, long amount) {
        NpcProfile npcSeller = data.profile(listing.sellerUuid);
        if (npcSeller != null) {
            npcSeller.coins = Math.max(0L, npcSeller.coins + amount);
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
        if (itemId.contains("stone") || itemId.contains("cobblestone")) return 1;
        return 2;
    }
}
