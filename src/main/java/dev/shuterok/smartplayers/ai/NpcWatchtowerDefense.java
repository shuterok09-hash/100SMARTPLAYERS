package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.piglin.Piglin;

import java.util.Comparator;

/** Defensive lookout for a completed watchtower; never loads chunks or steals an active fight. */
public final class NpcWatchtowerDefense {
    private static final double HORIZONTAL_RADIUS = 32.0D;
    private static final double VERTICAL_RADIUS = 16.0D;

    private NpcWatchtowerDefense() {
    }

    public static boolean acquireThreat(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        if (level == null || npc == null || profile == null || npc.getTarget() != null
                || !NpcSettlementBuilder.hasBuiltFacility(profile, "watchtower")
                || !NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    level.dimension().identifier().toString())) return false;

        BlockPos tower = NpcSettlementBuilder.facilityPosition(profile, "watchtower");
        if (tower == null || !level.hasChunkAt(tower)) return false;
        long now = level.getGameTime();
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.LinkedHashMap<>();
        if (now < profile.taskCooldowns.getOrDefault("watchtower_next_scan", 0L)) return false;

        var bounds = new net.minecraft.world.phys.AABB(
                tower.getX() - HORIZONTAL_RADIUS, tower.getY() - VERTICAL_RADIUS,
                tower.getZ() - HORIZONTAL_RADIUS, tower.getX() + HORIZONTAL_RADIUS + 1.0D,
                tower.getY() + VERTICAL_RADIUS + 1.0D, tower.getZ() + HORIZONTAL_RADIUS + 1.0D);
        Mob threat = level.getEntitiesOfClass(Mob.class, bounds,
                        mob -> mob.isAlive() && mob instanceof Enemy
                                && !(mob instanceof Piglin && NpcNetherExpedition.protectsPiglins(profile))
                                && NpcDimensionPolicy.withinTravelBounds(
                                        level.dimension().identifier().toString(),
                                        mob.blockPosition().getX(), mob.blockPosition().getZ())
                                && (mob.getTarget() == null || !mob.getTarget().isAlive()))
                .stream()
                .min(Comparator.comparingDouble(npc::distanceToSqr))
                .orElse(null);

        profile.taskCooldowns.put("watchtower_next_scan", now + 40L);
        if (threat == null || !NpcCombatEngagement.engageUnclaimedEnemy(npc, threat)) return false;

        npc.setTarget(threat);
        profile.lastThreatTick = now;
        profile.lastAction = "watchtower detected " + threat.getName().getString()
                + " and raised the settlement alarm";
        return true;
    }
}
