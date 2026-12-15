package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcResourcePool;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;

/**
 * Shared depletion and regrowth for physical and off-screen harvesting.
 *
 * <p>NPCs in the same biome and 64x64 region consume the same pool. Loaded chunks remain
 * authoritative for whether a physical harvest can happen; its result also debits this
 * ledger so the same NPC cannot receive a second resource allowance after unloading.</p>
 */
public final class NpcResourceLedger {
    private NpcResourceLedger() {
    }

    public static boolean harvest(SmartPlayersSavedData data, NpcProfile profile,
                                  String resource, int amount, long now) {
        if (data == null || profile == null || amount <= 0 || resource == null || resource.isBlank()) {
            return false;
        }
        String biome = profile.biomeId == null || profile.biomeId.isBlank()
                ? "minecraft:plains" : profile.biomeId;
        int capacity = NpcBiomeResources.resourceCapacity(biome, resource);
        if (capacity <= 0 || amount > capacity) return false;

        int regionX = Math.floorDiv(profile.x, 64);
        int regionZ = Math.floorDiv(profile.z, 64);
        String key = biome + "|" + regionX + "|" + regionZ + "|" + resource;
        NpcResourcePool pool = data.resourcePools.computeIfAbsent(
                key, ignored -> new NpcResourcePool(capacity, now));
        pool.stock = Math.max(0, Math.min(capacity, pool.stock));

        applyRegrowth(pool, resource, capacity, now);

        if (pool.stock < amount) {
            data.changed();
            return false;
        }
        pool.stock -= amount;
        data.changed();
        return true;
    }

    /**
     * Debits the same regional pool when an NPC harvests a real block in a loaded chunk.
     * Physical harvesting is never blocked by the abstract pool; the debit saturates at zero.
     * This prevents the NPC from harvesting real blocks near a player and then receiving a
     * second full allowance when it switches to off-screen simulation.
     */
    public static void recordPhysicalHarvest(SmartPlayersSavedData data, NpcProfile profile,
                                             String resource, int amount, long now) {
        if (data == null || profile == null || amount <= 0 || resource == null || resource.isBlank()) return;
        String biome = profile.biomeId == null || profile.biomeId.isBlank()
                ? "minecraft:plains" : profile.biomeId;
        int capacity = NpcBiomeResources.resourceCapacity(biome, resource);
        if (capacity <= 0) return;

        int regionX = Math.floorDiv(profile.x, 64);
        int regionZ = Math.floorDiv(profile.z, 64);
        String key = biome + "|" + regionX + "|" + regionZ + "|" + resource;
        NpcResourcePool pool = data.resourcePools.computeIfAbsent(
                key, ignored -> new NpcResourcePool(capacity, now));
        pool.stock = Math.max(0, Math.min(capacity, pool.stock));
        applyRegrowth(pool, resource, capacity, now);
        pool.stock = Math.max(0, pool.stock - amount);
        data.changed();
    }

    /** Records a real log, ore or stone block removed by a live or loaded-region NPC. */
    public static void recordPhysicalBlockHarvest(SmartPlayersSavedData data, NpcProfile profile,
                                                  String blockId, long now) {
        if (blockId == null || blockId.isBlank()) return;
        int separator = blockId.indexOf(':');
        String path = (separator >= 0 ? blockId.substring(separator + 1) : blockId)
                .toLowerCase(java.util.Locale.ROOT);
        String resource = "";
        if (path.endsWith("_log") || path.endsWith("_stem") || path.endsWith("_hyphae")) {
            resource = "wood";
        } else if (path.endsWith("_ore")) {
            resource = "ore";
        } else if (path.equals("stone") || path.equals("deepslate")
                || path.equals("cobblestone") || path.equals("cobbled_deepslate")
                || path.equals("granite") || path.equals("diorite") || path.equals("andesite")) {
            resource = "stone";
        }
        if (!resource.isBlank()) recordPhysicalHarvest(data, profile, resource, 1, now);
    }

    private static void applyRegrowth(NpcResourcePool pool, String resource, int capacity, long now) {
        long interval = NpcBiomeResources.resourceRegrowthInterval(resource);
        int regrowth = NpcBiomeResources.resourceRegrowthAmount(resource);
        if (interval <= 0L || interval == Long.MAX_VALUE || regrowth <= 0) return;
        if (now < pool.lastRegrowTick) {
            pool.lastRegrowTick = now;
            return;
        }
        long periods = (now - pool.lastRegrowTick) / interval;
        if (periods <= 0L) return;
        int regenerated = regrowthUnits(periods, regrowth, capacity);
        pool.stock = Math.min(capacity, pool.stock + regenerated);
        pool.lastRegrowTick += periods * interval;
    }

    public static int available(SmartPlayersSavedData data, NpcProfile profile,
                                String resource, long now) {
        if (profile == null) return 0;
        String biome = profile.biomeId == null || profile.biomeId.isBlank()
                ? "minecraft:plains" : profile.biomeId;
        return availableAt(data, biome, profile.x, profile.z, resource, now);
    }

    /** Estimates stock in a candidate 64x64 region without creating or loading that region. */
    public static int availableAt(SmartPlayersSavedData data, String biomeId, int x, int z,
                                  String resource, long now) {
        if (data == null || resource == null || resource.isBlank()) return 0;
        String biome = biomeId == null || biomeId.isBlank() ? "minecraft:plains" : biomeId;
        int capacity = NpcBiomeResources.resourceCapacity(biome, resource);
        if (capacity <= 0) return 0;
        int regionX = Math.floorDiv(x, 64);
        int regionZ = Math.floorDiv(z, 64);
        NpcResourcePool pool = data.resourcePools.get(biome + "|" + regionX + "|" + regionZ + "|" + resource);
        if (pool == null) return capacity;
        long interval = NpcBiomeResources.resourceRegrowthInterval(resource);
        int regrowth = NpcBiomeResources.resourceRegrowthAmount(resource);
        if (interval <= 0L || interval == Long.MAX_VALUE || regrowth <= 0 || now < pool.lastRegrowTick) {
            return Math.max(0, Math.min(capacity, pool.stock));
        }
        long periods = (now - pool.lastRegrowTick) / interval;
        int regenerated = regrowthUnits(periods, regrowth, capacity);
        return Math.min(capacity, Math.max(0, pool.stock) + regenerated);
    }

    /** Saturates before multiplication so very long worlds cannot overflow a long. */
    private static int regrowthUnits(long periods, int perPeriod, int capacity) {
        if (periods <= 0L || perPeriod <= 0 || capacity <= 0) return 0;
        long periodsToFill = ((long) capacity + perPeriod - 1L) / perPeriod;
        return periods >= periodsToFill ? capacity : (int) (periods * (long) perPeriod);
    }
}
