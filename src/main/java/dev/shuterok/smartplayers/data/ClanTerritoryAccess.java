package dev.shuterok.smartplayers.data;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

public final class ClanTerritoryAccess {
    private ClanTerritoryAccess() {
    }

    public static List<NpcClan> findClaims(SmartPlayersSavedData data, ServerLevel level, BlockPos position) {
        String dimension = level.dimension().identifier().toString();
        return data.clans.values().stream()
                .filter(clan -> dimension.equals(clan.dimension))
                .filter(clan -> {
                    long dx = (long) position.getX() - clan.homeX;
                    long dz = (long) position.getZ() - clan.homeZ;
                    long radius = Math.max(16, clan.territoryRadius);
                    return dx * dx + dz * dz <= radius * radius;
                })
                .sorted(Comparator.comparingLong(clan -> {
                    long dx = (long) position.getX() - clan.homeX;
                    long dz = (long) position.getZ() - clan.homeZ;
                    return dx * dx + dz * dz;
                }))
                .toList();
    }

    public static NpcClan findClaim(SmartPlayersSavedData data, ServerLevel level, BlockPos position) {
        return findClaims(data, level, position).stream().findFirst().orElse(null);
    }

    public static boolean canModify(SmartPlayersSavedData data, NpcClan territory, UUID playerId) {
        return territory == null || canModify(data, List.of(territory), playerId);
    }

    /**
     * Overlapping claims are cumulative: a player needs permission from every clan
     * whose territory contains the target block.
     */
    public static boolean canModify(SmartPlayersSavedData data, List<NpcClan> territories, UUID playerId) {
        if (territories == null || territories.isEmpty() || playerId == null) return true;
        NpcClan membership = data.playerClan(playerId);
        if (membership == null) return false;

        for (NpcClan territory : territories) {
            if (territory == null || membership.id.equals(territory.id)) continue;
            int relation = data.clanRelation(membership.id, territory.id);
            // Allies are granted build access; clans formally at war may raid. Neutral clans are protected.
            if (relation < 35 && relation > -55) return false;
        }
        return true;
    }
}
