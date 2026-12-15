package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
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
        boolean atHomeDimension = NpcLiveMaintenanceService.prepare(
                level, npc, profile, data, now);
        NpcActionExecutor.Result combatAction = NpcCombatActionExecutor.execute(
                level, npc, profile, data, now);
        if (combatAction.handled()) return;

        NpcActionExecutor.Result commandAction = NpcCommandActionExecutor.execute(
                level, npc, profile, now);
        if (commandAction.handled()) return;
        NpcActionExecutor.Result pickupAction = NpcPickupActionExecutor.execute(
                level, npc, profile, data, now);
        if (pickupAction.handled()) return;

        NpcLiveGoalAvailability goals = NpcLiveGoalAvailability.capture(level, profile, now);
        boolean atHomeDimension = goals.atHomeDimension();
        boolean inventoryHasRoom = goals.inventoryHasRoom();
        NpcDecisionController.Decision goalDecision = NpcDecisionController.decide(profile, now,
                goals.candidates().toArray(new NpcDecisionController.Candidate[0]));
        String selectedTask = goalDecision.taskId();

        NpcActionExecutor.Result netherAction = NpcNetherExpeditionActionExecutor.execute(
                level, npc, profile, data, now, selectedTask);
        if (netherAction.handled()) return;

        if ("construction".equals(selectedTask) && atHomeDimension
                && (NpcHouseBuilder.isConstructing(profile) || NpcSettlementBuilder.isConstructing(profile))) {
            NpcActionExecutor.executeConstructionTask(level, npc, profile, data, now);
            return;
        }
        NpcActionExecutor.Result constructionProject = NpcActionExecutor.executeConstructionProject(
                level, npc, profile, data, now, selectedTask,
                ("starter_home".equals(selectedTask) && goals.needsStarterHome())
                        || ("house_upgrade".equals(selectedTask) && goals.needsHouseUpgrade())
                        || ("facility_build".equals(selectedTask) && goals.needsFacility()));
        if (constructionProject.handled()) return;

        NpcActionExecutor.Result furnishingAction = NpcHomeFurnishingActionExecutor.execute(
                level, npc, profile, data, now, selectedTask, goals.needsFurnishing());
        if (furnishingAction.handled()) return;

        NpcActionExecutor.Result stationAction = NpcActionExecutor.executeStationTask(
                level, npc, profile, data, now, selectedTask,
                goals.stationWorksite(selectedTask), goals.stationEligible(selectedTask));
        if (stationAction.handled()) return;

        NpcActionExecutor.Result foodAction = NpcFoodActionExecutor.execute(
                level, npc, profile, data, now, selectedTask, goals.needsFood());
        if (foodAction.handled()) return;

        // Do not break natural blocks when the persistent inventory has no room for drops.
        if (!inventoryHasRoom) {
            npc.setTargetLog(null);
            wanderNearby(level, npc, profile);
            return;
        }

        NpcResourceTargetPlanner.Selection resourceSelection = NpcResourceTargetPlanner.select(
                level, npc, profile, data, now, selectedTask);
        if (resourceSelection.handled()) return;
        BlockPos target = resourceSelection.target();
        if (target == null) {
            wanderNearby(level, npc, profile);
            return;
        }

        NpcActionExecutor.Result resourceAction = NpcResourceActionExecutor.execute(
                level, npc, profile, data, now, selectedTask, target);
        if (resourceAction.handled()) return;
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

    /**
     * Ancient debris is concentrated deep in the Nether rather than beside the roof-level
     * expedition waypoint. Search its actual generation band separately, but only in
     * already-loaded chunks and only while a diamond-tier pickaxe can mine it.
     */



    private static void wanderNearby(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        NpcExplorationPlanner.tickLive(level, npc, profile);
    }

}
