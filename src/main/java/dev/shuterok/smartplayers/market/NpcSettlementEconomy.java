package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Shared warehouses and finite inter-settlement trade between nearby NPC clans. */
public final class NpcSettlementEconomy {
    private static final long TRADE_INTERVAL_TICKS = 1_200L;
    private static final long MAX_TRADE_DISTANCE_SQUARED = 512L * 512L;
    private static final int MAX_TRADE_PER_ITEM = 32;

    private NpcSettlementEconomy() {
    }

    public static void tick(ServerLevel level, SmartPlayersSavedData data, long now) {
        if (level == null || data == null || now % TRADE_INTERVAL_TICKS != 0L) return;

        List<NpcProfile> active = data.profiles.values().stream()
                .filter(profile -> profile != null && profile.alive
                        && profile.homeDimensionId != null
                        && profile.homeDimensionId.equals(level.dimension().identifier().toString()))
                .toList();

        for (NpcProfile profile : active) {
            NpcSettlementStorage.materializeVirtualStock(level, data, profile);
            NpcSettlementStorage.withdrawNeeded(level, data, profile);
        }
        for (NpcProfile profile : active) {
            NpcSettlementStorage.depositSurplus(level, data, profile);
        }
        tradeBetweenSettlements(data, now);
    }

    private static void tradeBetweenSettlements(SmartPlayersSavedData data, long now) {
        List<NpcClan> settlements = new ArrayList<>(data.clans.values());
        for (int buyerIndex = 0; buyerIndex < settlements.size(); buyerIndex++) {
            NpcClan buyer = settlements.get(buyerIndex);
            if (buyer.sharedInventory == null || buyer.treasury <= 0L) continue;
            for (int sellerIndex = 0; sellerIndex < settlements.size(); sellerIndex++) {
                if (buyerIndex == sellerIndex) continue;
                NpcClan seller = settlements.get(sellerIndex);
                if (seller.sharedInventory == null || seller.sharedInventory.isEmpty()
                        || !isNearby(buyer, seller)) continue;
                tradeOneResource(data, seller, buyer, now);
            }
        }
    }

    private static void tradeOneResource(SmartPlayersSavedData data, NpcClan seller,
                                         NpcClan buyer, long now) {
        List<Map.Entry<String, Integer>> stock = new ArrayList<>(seller.sharedInventory.entrySet());
        for (Map.Entry<String, Integer> entry : stock) {
            String itemId = entry.getKey();
            int available = entry.getValue() == null ? 0 : Math.max(0, entry.getValue());
            if (available <= 0) continue;
            int wanted = wantedBySettlement(data, buyer, itemId);
            if (wanted <= 0) continue;

            int quantity = Math.min(MAX_TRADE_PER_ITEM, Math.min(available, wanted));
            long unitPrice = NpcMarketEconomy.referencePrice(
                    data, itemId, NpcMarketplace.basePrice(itemId), now);
            int trust = buyer.tradeRelations.getOrDefault(seller.id, 0);
            long discountedUnit = Math.max(1L, unitPrice * (100L - Math.min(10, trust / 10)) / 100L);
            if (discountedUnit > Long.MAX_VALUE / Math.max(1, quantity)) continue;
            long total = discountedUnit * quantity;
            if (total <= 0L || buyer.treasury < total) continue;

            int remaining = available - quantity;
            if (remaining == 0) seller.sharedInventory.remove(itemId);
            else seller.sharedInventory.put(itemId, remaining);
            buyer.sharedInventory.merge(itemId, quantity,
                    (left, right) -> Math.min(64 * 36, left + right));

            buyer.treasury -= total;
            long fee = NpcMarketEconomy.transactionFee(total);
            long sellerCredit = Math.max(0L, total - fee);
            seller.treasury = SmartPlayersSavedData.saturatingAdd(
                    seller.treasury, sellerCredit + fee / 3L, Long.MAX_VALUE / 2L);
            buyer.tradeRelations.put(seller.id, Math.min(100, trust + 2));
            seller.tradeRelations.put(buyer.id,
                    Math.min(100, seller.tradeRelations.getOrDefault(buyer.id, 0) + 2));
            NpcMarketEconomy.recordTrade(data, itemId, quantity, now);
            notifySettlementMembers(data, seller, "Отгружено поселению " + buyer.name
                    + ": " + quantity + "x " + itemId + " за " + total + " coins.");
            notifySettlementMembers(data, buyer, "Получены поставки от " + seller.name
                    + ": " + quantity + "x " + itemId + " за " + total + " coins.");
            data.changed();
            return;
        }
    }

    private static int wantedBySettlement(SmartPlayersSavedData data, NpcClan clan, String itemId) {
        int wanted = 0;
        for (String memberId : clan.npcMembers) {
            NpcProfile member = data.profile(memberId);
            if (member == null || !member.alive) continue;
            wanted += NpcMarketDemand.wantedQuantity(member, itemId);
            if (wanted >= MAX_TRADE_PER_ITEM) return MAX_TRADE_PER_ITEM;
        }
        int alreadyStored = Math.max(0, clan.sharedInventory.getOrDefault(itemId, 0));
        return Math.max(0, wanted - alreadyStored);
    }

    private static boolean isNearby(NpcClan first, NpcClan second) {
        if (first == null || second == null || first.dimension == null
                || !first.dimension.equals(second.dimension)) return false;
        long dx = (long) first.homeX - second.homeX;
        long dz = (long) first.homeZ - second.homeZ;
        return dx * dx + dz * dz <= MAX_TRADE_DISTANCE_SQUARED;
    }

    private static void notifySettlementMembers(SmartPlayersSavedData data, NpcClan clan, String message) {
        for (String memberId : clan.npcMembers) {
            NpcProfile profile = data.profile(memberId);
            if (profile != null) profile.lastAction = message;
        }
    }
}
