package dev.shuterok.smartplayers.market;

import dev.shuterok.smartplayers.data.NpcClan;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Functional personal and clan warehouses. Loaded chunks use real vanilla chest/barrel
 * containers; unloaded chunks use a persistent stock ledger, materialized back into the
 * real containers once their chunks are naturally loaded again.
 */
public final class NpcSettlementStorage {
    private static final int MAX_VIRTUAL_STOCK_PER_ITEM = 64 * 36;
    private static final int MAX_TRANSFER_PER_CYCLE = 64;

    private record StorageAccess(BlockPos position, Container container) {
    }

    private NpcSettlementStorage() {
    }

    public static boolean hasStorage(NpcProfile profile) {
        if (profile == null) return false;
        return hasBuiltWarehouse(profile) || profile.homeFurnished && built(profile, "home_chest")
                || NpcSettlementBuilder.hasBuiltFacility(profile, "sawmill")
                || NpcSettlementBuilder.hasBuiltFacility(profile, "stable")
                || NpcSettlementBuilder.hasBuiltFacility(profile, "farmstead")
                || NpcSettlementBuilder.hasBuiltFacility(profile, "market");
    }

    /**
     * True when the live task planner can make a real transfer this tick: deposit
     * surplus, replenish a currently missing requirement, or flush virtual stock
     * into a loaded chest. A full chest/warehouse does not create a permanent task.
     */
    public static boolean hasWork(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        if (level == null || data == null || profile == null || !profile.alive || !hasStorage(profile)) return false;
        List<StorageAccess> containers = loadedContainers(level, data, profile);
        Map<String, Integer> virtual = virtualStorage(data, profile);

        if (!containers.isEmpty()) {
            for (Map.Entry<String, Integer> entry : virtual.entrySet()) {
                if (entry.getValue() != null && entry.getValue() > 0
                        && hasInsertRoom(containers, entry.getKey())) return true;
            }
        }

        if (profile.inventory != null) {
            for (Map.Entry<String, Integer> entry : profile.inventory.entrySet()) {
                int amount = entry.getValue() == null ? 0 : entry.getValue();
                int surplus = Math.max(0, amount - NpcMarketplace.reserveFor(profile, entry.getKey(), amount));
                if (surplus > 0 && (canDepositToVirtual(data, profile, entry.getKey())
                        || hasInsertRoom(containers, entry.getKey()))) return true;
            }
        }

        for (String itemId : marketItems()) {
            int missing = Math.min(NpcMarketDemand.wantedQuantity(profile, itemId),
                    profile.inventoryRoomForItem(itemId));
            if (missing > 0 && (countInContainers(containers, itemId) > 0
                    || stockCount(virtual, itemId) > 0)) return true;
        }
        return false;
    }

    /** Allows the survival candidate to give the warehouse precedence over food gathering. */
    public static boolean hasFoodAvailable(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        if (level == null || data == null || profile == null || !hasStorage(profile)) return false;
        List<StorageAccess> containers = loadedContainers(level, data, profile);
        Map<String, Integer> virtual = virtualStorage(data, profile);
        for (String itemId : marketItems()) {
            if (!NpcProfile.isFood(itemId)) continue;
            int missing = Math.min(NpcMarketDemand.wantedQuantity(profile, itemId),
                    profile.inventoryRoomForItem(itemId));
            if (missing > 0 && (countInContainers(containers, itemId) > 0
                    || stockCount(virtual, itemId) > 0)) return true;
        }
        return false;
    }

    private static int stockCount(Map<String, Integer> stock, String itemId) {
        if (stock == null || itemId == null) return 0;
        Integer value = stock.get(itemId);
        return value == null ? 0 : Math.max(0, value);
    }

    private static boolean canDepositToVirtual(SmartPlayersSavedData data, NpcProfile profile, String itemId) {
        return stockCount(virtualStorage(data, profile), itemId)
                < MAX_VIRTUAL_STOCK_PER_ITEM;
    }

    private static boolean hasInsertRoom(List<StorageAccess> containers, String itemId) {
        Item item = findItem(itemId);
        if (item == null) return false;
        if (containers == null || containers.isEmpty()) return false;
        for (StorageAccess access : containers) {
            Container container = access.container();
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                ItemStack existing = container.getItem(slot);
                if (existing.isEmpty() && container.canPlaceItem(slot, new ItemStack(item))) return true;
                if (existing.is(item) && existing.getCount() < existing.getMaxStackSize()
                        && container.canPlaceItem(slot, new ItemStack(item))) return true;
            }
        }
        return false;
    }

    private static int countInContainers(List<StorageAccess> containers, String itemId) {
        Item item = findItem(itemId);
        if (item == null || containers == null) return 0;
        int count = 0;
        for (StorageAccess access : containers) {
            Container container = access.container();
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                ItemStack stack = container.getItem(slot);
                if (stack.is(item)) count += stack.getCount();
            }
        }
        return count;
    }

    private static boolean hasBuiltWarehouse(NpcProfile profile) {
        return profile != null && NpcSettlementBuilder.hasBuiltFacility(profile, "warehouse");
    }

    private static boolean built(NpcProfile profile, String key) {
        return profile != null && profile.structureSites != null
                && profile.structureSites.getOrDefault(key, "").startsWith("built|");
    }

    private static List<NpcProfile> storageOwners(SmartPlayersSavedData data, NpcProfile profile) {
        if (profile == null) return List.of();
        if (profile.clanId == null || profile.clanId.isBlank()) return List.of(profile);
        NpcClan clan = data.clans.get(profile.clanId);
        if (clan == null) return List.of(profile);
        List<NpcProfile> owners = new ArrayList<>();
        for (String id : clan.npcMembers) {
            NpcProfile member = data.profile(id);
            if (member != null && member.alive
                    && NpcDimensionPolicySame.same(profile.homeDimensionId, member.homeDimensionId)) {
                owners.add(member);
            }
        }
        if (!owners.contains(profile)) owners.add(profile);
        return owners;
    }

    private static List<StorageAccess> loadedContainers(ServerLevel level,
                                                         SmartPlayersSavedData data,
                                                         NpcProfile profile) {
        Map<Long, StorageAccess> result = new LinkedHashMap<>();
        for (NpcProfile owner : storageOwners(data, profile)) {
            if (!NpcDimensionPolicySame.same(owner.homeDimensionId,
                    level.dimension().identifier().toString())) continue;

            if (hasBuiltWarehouse(owner)) {
                BlockPos base = NpcSettlementBuilder.facilityPosition(owner, "warehouse");
                if (base != null) {
                    addContainer(level, result, base.offset(-1, 1, -1));
                    addContainer(level, result, base.offset(1, 1, -1));
                    addContainer(level, result, base.offset(-1, 1, 1));
                    addContainer(level, result, base.offset(1, 1, 1));
                }
            }

            if (owner.homeFurnished && built(owner, "home_chest")) {
                BlockPos home = new BlockPos(owner.homeX, owner.homeY, owner.homeZ);
                addContainer(level, result, home.offset(1, 1, -1));
            }

            // Profession facilities are real working storage, not decorative barrels.
            for (String facility : List.of("sawmill", "stable", "farmstead")) {
                if (!NpcSettlementBuilder.hasBuiltFacility(owner, facility)) continue;
                BlockPos base = NpcSettlementBuilder.facilityPosition(owner, facility);
                if (base != null) addContainer(level, result, base.offset(1, 1, -1));
            }
            if (NpcSettlementBuilder.hasBuiltFacility(owner, "market")) {
                BlockPos base = NpcSettlementBuilder.facilityPosition(owner, "market");
                if (base != null) {
                    addContainer(level, result, base.offset(-1, 1, -1));
                    addContainer(level, result, base.offset(1, 1, -1));
                }
            }
        }
        return new ArrayList<>(result.values());
    }

    private static void addContainer(ServerLevel level, Map<Long, StorageAccess> result, BlockPos pos) {
        if (pos == null || !level.hasChunkAt(pos)) return;
        if (level.getBlockEntity(pos) instanceof Container container) {
            result.putIfAbsent(pos.asLong(), new StorageAccess(pos.immutable(), container));
        }
    }

    /** Move safely expendable stock into a real warehouse or persistent unloaded-stock ledger. */
    public static int depositSurplus(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        if (profile == null || !profile.alive || !hasStorage(profile) || profile.inventory == null) return 0;
        List<StorageAccess> containers = loadedContainers(level, data, profile);
        Map<String, Integer> source = new LinkedHashMap<>(profile.inventory);
        int deposited = 0;
        for (Map.Entry<String, Integer> entry : source.entrySet()) {
            String itemId = entry.getKey();
            int amount = entry.getValue() == null ? 0 : entry.getValue();
            int reserve = NpcMarketplace.reserveFor(profile, itemId, amount);
            int surplus = Math.max(0, amount - reserve);
            int offering = Math.min(MAX_TRANSFER_PER_CYCLE, surplus);
            if (offering <= 0) continue;

            int stored = 0;
            if (!containers.isEmpty()) {
                stored = insertIntoContainers(containers, itemId, offering);
            }
            // A loaded chest may be full or have room for only part of this stack.
            // Keep the remaining surplus in the persistent ledger instead of dropping
            // it on the floor or making the storage task spin forever.
            if (stored < offering) {
                stored += addToVirtualStorage(data, profile, itemId, offering - stored);
            }
            if (stored > 0 && profile.takeItem(itemId, stored)) {
                deposited += stored;
                profile.lastAction = "stored " + stored + " " + itemId + " in the settlement warehouse";
            }
        }
        if (deposited > 0) data.changed();
        return deposited;
    }

    /** Restore virtual stock to real chests as soon as the warehouse chunk is loaded. */
    public static int materializeVirtualStock(ServerLevel level, SmartPlayersSavedData data,
                                              NpcProfile profile) {
        if (profile == null || !hasStorage(profile)) return 0;
        List<StorageAccess> containers = loadedContainers(level, data, profile);
        if (containers.isEmpty()) return 0;
        Map<String, Integer> stock = virtualStorage(data, profile);
        int moved = 0;
        for (Map.Entry<String, Integer> entry : new ArrayList<>(stock.entrySet())) {
            int amount = Math.min(MAX_TRANSFER_PER_CYCLE, Math.max(0, entry.getValue()));
            if (amount <= 0) continue;
            int accepted = insertIntoContainers(containers, entry.getKey(), amount);
            if (accepted <= 0) continue;
            stock.put(entry.getKey(), Math.max(0, stock.getOrDefault(entry.getKey(), 0) - accepted));
            if (stock.get(entry.getKey()) <= 0) stock.remove(entry.getKey());
            moved += accepted;
        }
        if (moved > 0) data.changed();
        return moved;
    }

    /** Withdraw profession/build/survival requirements from shared stock before buying them. */
    public static int withdrawNeeded(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        if (profile == null || !profile.alive || !hasStorage(profile)) return 0;
        List<StorageAccess> containers = loadedContainers(level, data, profile);
        int withdrawn = 0;
        for (String itemId : marketItems()) {
            int wanted = NpcMarketDemand.wantedQuantity(profile, itemId);
            int room = profile.inventoryRoomForItem(itemId);
            int count = Math.min(MAX_TRANSFER_PER_CYCLE, Math.min(wanted, room));
            if (count <= 0) continue;

            int taken = containers.isEmpty()
                    ? 0 : withdrawFromContainers(containers, profile, itemId, count);
            // Real stock is preferred, but a partly filled chest must not hide the
            // remainder of the shared/offline ledger from an NPC with a real warehouse.
            if (taken < count) {
                taken += removeFromVirtualStorage(data, profile, itemId, count - taken);
            }
            withdrawn += taken;
        }
        if (withdrawn > 0) {
            profile.lastAction = "withdrew required supplies from the settlement warehouse";
            data.changed();
        }
        return withdrawn;
    }

    private static List<String> marketItems() {
        return List.of(
                "minecraft:wheat_seeds", "minecraft:carrot", "minecraft:potato",
                "minecraft:bone_meal", "minecraft:oak_sapling", "minecraft:spruce_sapling",
                "minecraft:torch", "minecraft:coal", "minecraft:arrow", "minecraft:bow",
                "minecraft:string", "minecraft:leather", "minecraft:flint", "minecraft:feather",
                "minecraft:iron_ingot", "minecraft:gold_ingot", "minecraft:diamond",
                "minecraft:emerald", "minecraft:lapis_lazuli", "minecraft:obsidian",
                "minecraft:bookshelf", "minecraft:netherite_ingot", "minecraft:cobblestone",
                "minecraft:stone_bricks", "minecraft:glass", "minecraft:oak_log",
                "minecraft:oak_planks", "minecraft:bread", "minecraft:cooked_beef");
    }

    private static int insertIntoContainers(List<StorageAccess> containers, String itemId, int amount) {
        Item item = findItem(itemId);
        if (item == null || amount <= 0) return 0;
        int remaining = amount;
        for (StorageAccess access : containers) {
            Container container = access.container();
            for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                ItemStack existing = container.getItem(slot);
                if (!existing.isEmpty() && !existing.is(item)) continue;
                if (!container.canPlaceItem(slot, new ItemStack(item))) continue;
                int max = existing.isEmpty() ? item.getDefaultMaxStackSize()
                        : Math.max(1, existing.getMaxStackSize());
                int room = existing.isEmpty() ? max : Math.max(0, max - existing.getCount());
                if (room <= 0) continue;
                int moved = Math.min(room, remaining);
                if (existing.isEmpty()) {
                    container.setItem(slot, new ItemStack(item, moved));
                } else {
                    existing.grow(moved);
                    container.setChanged();
                }
                remaining -= moved;
                container.setChanged();
            }
            if (remaining <= 0) break;
        }
        return amount - remaining;
    }

    private static int withdrawFromContainers(List<StorageAccess> containers, NpcProfile profile,
                                              String itemId, int amount) {
        Item item = findItem(itemId);
        if (item == null || amount <= 0) return 0;
        int remaining = amount;
        int total = 0;
        for (StorageAccess access : containers) {
            Container container = access.container();
            for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
                ItemStack existing = container.getItem(slot);
                if (existing.isEmpty() || !existing.is(item)) continue;
                int take = Math.min(remaining, existing.getCount());
                int before = profile.countItem(itemId);
                profile.addItem(itemId, take);
                int accepted = profile.countItem(itemId) - before;
                if (accepted <= 0) continue;
                container.removeItem(slot, accepted);
                container.setChanged();
                remaining -= accepted;
                total += accepted;
            }
            if (remaining <= 0) break;
        }
        return total;
    }

    private static int addToVirtualStorage(SmartPlayersSavedData data, NpcProfile profile,
                                           String itemId, int amount) {
        Map<String, Integer> stock = virtualStorage(data, profile);
        int current = Math.max(0, stock.getOrDefault(itemId, 0));
        int accepted = Math.min(amount, Math.max(0, MAX_VIRTUAL_STOCK_PER_ITEM - current));
        if (accepted > 0) stock.put(itemId, current + accepted);
        return accepted;
    }

    private static int removeFromVirtualStorage(SmartPlayersSavedData data, NpcProfile profile,
                                                String itemId, int amount) {
        Map<String, Integer> stock = virtualStorage(data, profile);
        int current = Math.max(0, stock.getOrDefault(itemId, 0));
        int take = Math.min(amount, current);
        if (take > 0) {
            int remaining = current - take;
            if (remaining == 0) stock.remove(itemId);
            else stock.put(itemId, remaining);
            int before = profile.countItem(itemId);
            profile.addItem(itemId, take);
            int accepted = profile.countItem(itemId) - before;
            if (accepted < take) {
                int rollback = take - accepted;
                stock.merge(itemId, rollback, Integer::sum);
                return accepted;
            }
        }
        return take;
    }

    private static Map<String, Integer> virtualStorage(SmartPlayersSavedData data, NpcProfile profile) {
        NpcClan clan = profile.clanId == null || profile.clanId.isBlank()
                ? null : data.clans.get(profile.clanId);
        return clan == null ? profile.storageInventory : clan.sharedInventory;
    }

    private static Item findItem(String itemId) {
        try {
            Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
            return item == net.minecraft.world.item.Items.AIR ? null : item;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static final class NpcDimensionPolicySame {
        private NpcDimensionPolicySame() {
        }
        private static boolean same(String first, String second) {
            if (first == null || first.isBlank()) return second == null || second.isBlank();
            return first.equals(second);
        }
    }
}
