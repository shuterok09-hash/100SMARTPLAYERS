package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcResourcePool;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;

/**
 * Shared depletion and regrowth for off-screen harvesting.
 *
 * <p>NPCs in the same biome and 64x64 region consume the same pool. Real loaded chunks
 * continue to use actual blocks, drops and vanilla regrowth instead of this abstraction.</p>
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

        long interval = NpcBiomeResources.resourceRegrowthInterval(resource);
        int regrowth = NpcBiomeResources.resourceRegrowthAmount(resource);
        if (interval > 0L && interval < Long.MAX_VALUE && regrowth > 0) {
            if (now < pool.lastRegrowTick) {
                pool.lastRegrowTick = now;
            } else {
                long periods = (now - pool.lastRegrowTick) / interval;
                if (periods > 0L) {
                    long restored = Math.min((long) capacity,
                            (long) pool.stock + Math.min((long) capacity, periods * (long) regrowth));
                    pool.stock = (int) restored;
                    pool.lastRegrowTick += periods * interval;
                }
            }
        }

        if (pool.stock < amount) {
            data.changed();
            return false;
        }
        pool.stock -= amount;
        data.changed();
        return true;
    }

    public static int available(SmartPlayersSavedData data, NpcProfile profile,
                                String resource, long now) {
        if (data == null || profile == null || resource == null || resource.isBlank()) return 0;
        String biome = profile.biomeId == null || profile.biomeId.isBlank()
                ? "minecraft:plains" : profile.biomeId;
        int capacity = NpcBiomeResources.resourceCapacity(biome, resource);
        int regionX = Math.floorDiv(profile.x, 64);
        int regionZ = Math.floorDiv(profile.z, 64);
        NpcResourcePool pool = data.resourcePools.get(biome + "|" + regionX + "|" + regionZ + "|" + resource);
        if (pool == null) return capacity;
        long interval = NpcBiomeResources.resourceRegrowthInterval(resource);
        int regrowth = NpcBiomeResources.resourceRegrowthAmount(resource);
        if (interval <= 0L || interval == Long.MAX_VALUE || regrowth <= 0 || now < pool.lastRegrowTick) {
            return Math.max(0, Math.min(capacity, pool.stock));
        }
        long periods = (now - pool.lastRegrowTick) / interval;
        long restored = Math.min((long) capacity,
                (long) Math.max(0, pool.stock) + Math.min((long) capacity, periods * (long) regrowth));
        return (int) restored;
    }
}
