package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcFarming;
import dev.shuterok.smartplayers.sim.NpcLootCollection;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcSurvivalNeeds;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Performs deterministic, non-exclusive live-world maintenance before autonomous
 * decisions: profile sync, equipment materialization, farming, hunger and Nether prep.
 *
 * These maintenance effects do not compete for the active task slot; they keep the
 * NPC's persistent survival state and physical entity in sync before goal selection.
 */
public final class NpcLiveMaintenanceService {
    private NpcLiveMaintenanceService() {
    }

    /**
     * Run all pre-decision maintenance and return whether the NPC is currently in
     * the dimension where its home and facilities are stored.
     */
    public static boolean prepare(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now
    ) {
        if (level == null || npc == null || profile == null || data == null) return false;

        NpcLootCollection.materializePendingDrops(level, npc.blockPosition(), profile, data);
        if (!npc.isSmartPlayersEquipmentInitialized()) {
            NpcEquipmentService.restoreEquipment(npc, profile);
        }

        NpcStrategicPlanner.refresh(profile, now);
        craftFood(profile);
        NpcEquipmentService.craftTools(profile);
        NpcEquipmentService.equipTool(npc, profile);
        NpcArmorCrafting.craftBestArmor(profile);
        NpcStrategicPlanner.refresh(profile, now);
        NpcEquipmentService.equipArmor(npc, profile);
        npc.setSmartPlayersEquipmentInitialized(true);

        boolean atHomeDimension = NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                level.dimension().identifier().toString());
        if (atHomeDimension) {
            NpcFarming.plantNearby(level, npc.blockPosition(), profile);
            NpcFarming.createFarmPlot(level, profile);
        }
        if (atHomeDimension && "farmer".equals(profile.profession)) {
            BlockPos farmCenter = NpcFarming.farmCenter(profile);
            if (farmCenter != null) NpcFarming.gatherSeedsFromGrass(level, farmCenter, profile);
            NpcFarming.workFarm(level, profile);
        }

        maintainHunger(level, npc, profile, now);
        NpcNetherExpedition.preparePortalMaterials(level, npc, profile);
        NpcNetherExpedition.maintainPiglinBarter(level, npc, profile, now);
        return atHomeDimension;
    }

    private static void craftFood(NpcProfile profile) {
        if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
    }

    private static void maintainHunger(ServerLevel level, SmartPlayerEntity npc,
                                       NpcProfile profile, long now) {
        NpcSurvivalNeeds.advanceHunger(profile, now);

        String eaten = NpcSurvivalNeeds.consumeFood(profile);
        if (!eaten.isBlank()) {
            npc.heal(NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.lastAction = "ate " + eaten;
        }

        int starvationDamage = NpcSurvivalNeeds.advanceStarvation(profile, now);
        if (starvationDamage > 0) {
            npc.hurtServer(level, level.damageSources().starve(), (float) starvationDamage);
        }
        profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));
    }
}
