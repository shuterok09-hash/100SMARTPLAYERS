package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Coordinates the live AI pipeline after maintenance has synchronized the NPC state.
 *
 * The orchestrator owns ordering and fallback between specialized services, but never
 * implements combat, resource discovery, navigation, crafting or construction itself.
 */
public final class NpcLiveDecisionOrchestrator {
    private NpcLiveDecisionOrchestrator() {
    }

    public static void tick(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now
    ) {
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

    private static void wanderNearby(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        NpcExplorationPlanner.tickLive(level, npc, profile);
    }
}
