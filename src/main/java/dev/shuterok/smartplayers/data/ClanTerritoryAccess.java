package dev.shuterok.smartplayers.data;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Comparator;
import java.util.UUID;

public final class ClanTerritoryAccess {
    private ClanTerritoryAccess() {
    }

    public static NpcClan findClaim(SmartPlayersSavedData data, ServerLevel level, BlockPos position) {
        String dimension = level.dimension().identifier().toString();
        return data.clans.values().stream()
                .filter(clan -> dimension.equals(clan.dimension))
                .filter(clan -> {
                    long dx = (long) position.getX() - clan.homeX;
                    long dz = (long) position.getZ() - clan.homeZ;
                    long radius = Math.max(16, clan.territoryRadius);
                    return dx * dx + dz * dz <= radius * radius;
                })
                .min(Comparator.comparingLong(clan -> {
                    long dx = (long) position.getX() - clan.homeX;
                    long dz = (long) position.getZ() - clan.homeZ;
                    return dx * dx + dz * dz;
                }))
                .orElse(null);
    }

    public static boolean canModify(SmartPlayersSavedData data, NpcClan territory, UUID playerId) {
        if (territory == null || playerId == null) return true;
        NpcClan membership = data.playerClan(playerId);
        if (membership == null) return false;
        if (membership.id.equals(territory.id)) return true;

        int relation = data.clanRelation(membership.id, territory.id);
        // Allies are granted build access; clans formally at war may raid. Neutral clans are protected.
        return relation >= 35 || relation <= -55;
    }
}
