package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

public final class LiveNpcBrain {

    private LiveNpcBrain() {
    }

    public static void tick(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level)) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null || !profile.alive) return;

        profile.x = npc.blockPosition().getX();
        profile.y = npc.blockPosition().getY();
        profile.z = npc.blockPosition().getZ();
        profile.dimensionId = level.dimension().identifier().toString();
        profile.biomeId = level.getBiome(npc.blockPosition()).unwrapKey()
                .map(key -> key.identifier().toString()).orElse(profile.biomeId);
        profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));

        long now = level.getGameTime();
        NpcLiveMaintenanceService.prepare(level, npc, profile, data, now);
        NpcLiveDecisionOrchestrator.tick(level, npc, profile, data, now);
    }

    public static void onAttackHit(SmartPlayerEntity npc) {
        NpcEquipmentService.onAttackHit(npc);
    }

    /** Restores saved equipment before a materialized NPC can be attacked. */
    public static void restoreEquipment(SmartPlayerEntity npc, NpcProfile profile) {
        NpcEquipmentService.restoreEquipment(npc, profile);
    }

    /** Syncs armor only after vanilla has applied damage and durability loss. */
    public static void onDamaged(SmartPlayerEntity npc) {
        NpcEquipmentService.onDamaged(npc);
    }

    /** Test-facing locator for a loaded, supported and hazard-free descent block. */
    public static BlockPos findSafeNetherDescentTarget(ServerLevel level, SmartPlayerEntity npc,
                                                       BlockPos origin, NpcProfile profile) {
        return NpcResourceTargetPlanner.findSafeNetherDescentTarget(level, npc, origin, profile);
    }

    /** Test-facing locator for the next lower feet cell after its doorway has been cleared. */
    public static BlockPos findSafeNetherDescentPosition(ServerLevel level, SmartPlayerEntity npc,
                                                         BlockPos origin, NpcProfile profile) {
        return NpcResourceTargetPlanner.findSafeNetherDescentPosition(level, npc, origin, profile);
    }

    private static void wanderNearby(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        NpcExplorationPlanner.tickLive(level, npc, profile);
    }

}
