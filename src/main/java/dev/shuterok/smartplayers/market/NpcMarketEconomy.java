package dev.shuterok.smartplayers.market;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import dev.shuterok.smartplayers.data.AuctionListing;
import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcMarketStat;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Shared market ledger for finite supply/demand, dynamic reference prices, fees and listing
 * expiration. Stats decay over world time and are saved with the world, not held in RAM only.
 */
public final class NpcMarketEconomy {
    public static final long LISTING_LIFETIME_TICKS = 7L * 24_000L;
    private static final long DECAY_INTERVAL_TICKS = 24_000L;
    private static final long MAX_MARKET_UNITS = 1_000_000_000L;

    private NpcMarketEconomy() {
    }

    private static NpcMarketStat stat(SmartPlayersSavedData data, String itemId, long now) {
        if (data == null || itemId == null || itemId.isBlank()) return new NpcMarketStat();
        NpcMarketStat stat = data.marketStats.computeIfAbsent(itemId, ignored -> {
            NpcMarketStat created = new NpcMarketStat();
            created.lastUpdatedTick = Math.max(0L, now);
            return created;
        });
        long previousTick = stat.lastUpdatedTick;
        long previousSupply = stat.supplyUnits;
        long previousDemand = stat.demandUnits;
        long previousTrades = stat.tradedUnits;
        decay(stat, now);
        if (previousTick != stat.lastUpdatedTick || previousSupply != stat.supplyUnits
                || previousDemand != stat.demandUnits || previousTrades != stat.tradedUnits) {
            data.changed();
        }
        return stat;
    }

    private static void decay(NpcMarketStat stat, long now) {
        if (stat == null) return;
        now = Math.max(0L, now);
        if (stat.lastUpdatedTick <= 0L || now < stat.lastUpdatedTick) {
            stat.lastUpdatedTick = now;
            return;
        }
        long periods = (now - stat.lastUpdatedTick) / DECAY_INTERVAL_TICKS;
        if (periods <= 0L) return;
        // Repeated 7/8 decay gives old signals a useful tail without overflowing or
        // requiring a long loop after a server has been offline for months.
        int steps = (int) Math.min(256L, periods);
        for (int i = 0; i < steps; i++) {
            stat.supplyUnits = stat.supplyUnits * 7L / 8L;
            stat.demandUnits = stat.demandUnits * 7L / 8L;
            stat.tradedUnits = stat.tradedUnits * 7L / 8L;
        }
        stat.lastUpdatedTick = now;
    }

    public static void recordSupply(SmartPlayersSavedData data, String itemId, long amount, long now) {
        if (amount <= 0L) return;
        NpcMarketStat stat = stat(data, itemId, now);
        stat.supplyUnits = Math.min(MAX_MARKET_UNITS, stat.supplyUnits + amount);
        data.changed();
    }

    public static void recordDemand(SmartPlayersSavedData data, String itemId, long amount, long now) {
        if (amount <= 0L) return;
        NpcMarketStat stat = stat(data, itemId, now);
        stat.demandUnits = Math.min(MAX_MARKET_UNITS, stat.demandUnits + amount);
        data.changed();
    }

    public static void recordTrade(SmartPlayersSavedData data, String itemId, long amount, long now) {
        if (amount <= 0L) return;
        NpcMarketStat stat = stat(data, itemId, now);
        stat.supplyUnits = Math.max(0L, stat.supplyUnits - amount);
        stat.demandUnits = Math.max(0L, stat.demandUnits - amount);
        stat.tradedUnits = Math.min(MAX_MARKET_UNITS, stat.tradedUnits + amount);
        stat.lastTradeTick = Math.max(0L, now);
        data.changed();
    }

    public static long referencePrice(SmartPlayersSavedData data, String itemId, int baseUnitPrice, long now) {
        int base = Math.max(1, baseUnitPrice);
        NpcMarketStat stat = stat(data, itemId, now);
        long totalSignal = stat.supplyUnits + stat.demandUnits + 8L;
        double pressure = (double) (stat.demandUnits - stat.supplyUnits) / (double) totalSignal;
        double multiplier = Math.max(0.60D, Math.min(1.80D, 1.0D + pressure * 0.80D));
        return Math.max(1L, Math.round(base * multiplier));
    }

    public static long listingFee(long askPrice) {
        if (askPrice <= 0L) return 0L;
        return Math.max(1L, ceilPercent(askPrice, 2));
    }

    public static long transactionFee(long salePrice) {
        if (salePrice <= 1L) return 0L;
        // Never allow a fee to consume the entire sale. Even a one-coin bargain must
        // credit one coin to the seller; larger transactions still pay the 3% fee.
        return Math.min(salePrice - 1L, Math.max(1L, ceilPercent(salePrice, 3)));
    }

    private static long ceilPercent(long value, long percent) {
        if (value <= 0L || percent <= 0L) return 0L;
        if (value > Long.MAX_VALUE / percent) return value;
        return Math.max(1L, (value * percent + 99L) / 100L);
    }

    public static long sellerProceeds(long salePrice) {
        return Math.max(0L, salePrice - transactionFee(salePrice));
    }

    /**
     * Expired player lots are returned through persistent mailbox; NPC lots return to their
     * saved inventory. A full destination defers expiration instead of destroying the item.
     */
    public static int expireListings(ServerLevel level, SmartPlayersSavedData data, long now) {
        if (level == null || data == null || data.auction.isEmpty()) return 0;
        List<Long> expired = new ArrayList<>();
        int returned = 0;
        RegistryAccess registries = level.registryAccess();
        for (AuctionListing listing : data.auction.values()) {
            if (listing == null) continue;
            if (listing.expiresAtTick <= 0L) {
                listing.createdAtTick = Math.max(0L, listing.createdAtTick == 0L ? now : listing.createdAtTick);
                listing.expiresAtTick = safeExpiry(now, LISTING_LIFETIME_TICKS);
                data.changed();
                continue;
            }
            if (now < listing.expiresAtTick) continue;

            ItemStack stack;
            try {
                stack = ItemStack.CODEC.parse(RegistryOps.create(JsonOps.INSTANCE, registries),
                        JsonParser.parseString(listing.stackData)).getOrThrow();
            } catch (RuntimeException exception) {
                // Keep corrupted lots visible to an administrator; never silently delete inventory.
                listing.expiresAtTick = safeExpiry(now, 1_200L);
                data.changed();
                continue;
            }
            if (stack.isEmpty()) {
                listing.expiresAtTick = safeExpiry(now, 1_200L);
                data.changed();
                continue;
            }

            NpcProfile npcSeller = data.profile(listing.sellerUuid);
            boolean delivered;
            if (npcSeller != null) {
                String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                boolean canReceive = stack.isComponentsPatchEmpty() && !stack.isDamageableItem()
                        ? npcSeller.inventoryRoomForItem(itemId) >= stack.getCount()
                        : stack.getCount() == 1 && npcSeller.canAddStack(stack, registries);
                if (!canReceive) {
                    delivered = false;
                } else {
                    int accepted = npcSeller.addStack(stack, registries);
                    delivered = accepted == stack.getCount();
                    if (!delivered && accepted > 0) npcSeller.takeItem(itemId, accepted);
                }
                if (delivered) {
                    npcSeller.lastAction = "received an expired auction lot back into inventory";
                    data.addMailboxMessage(npcSeller.uuid, "Истёк срок лота #" + listing.id
                            + "; предмет возвращён в инвентарь.");
                }
            } else {
                String encoded;
                try {
                    encoded = ItemStack.CODEC.encodeStart(RegistryOps.create(JsonOps.INSTANCE, registries),
                            stack.copy()).getOrThrow().toString();
                } catch (RuntimeException exception) {
                    listing.expiresAtTick = safeExpiry(now, 1_200L);
                    data.changed();
                    continue;
                }
                delivered = data.addMailboxItem(listing.sellerUuid, encoded);
                if (delivered) data.addMailboxMessage(listing.sellerUuid,
                        "Истёк срок лота #" + listing.id + "; предмет возвращён в /ah mailbox.");
            }
            if (delivered) {
                expired.add(listing.id);
                returned++;
            } else {
                listing.expiresAtTick = safeExpiry(now, 1_200L);
                data.changed();
            }
        }
        for (Long id : expired) data.removeListing(id);
        return returned;
    }

    private static long safeExpiry(long now, long duration) {
        if (now >= Long.MAX_VALUE / 2L - duration) return Long.MAX_VALUE / 2L;
        return Math.max(0L, now) + duration;
    }
}
