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
 * The orchestrator owns candidate availability and stage priorities only. The action
 * pipeline enforces one executor per tick; specialized services implement each action.
 */
public final class NpcLiveDecisionOrchestrator {
    private static final int PRIORITY_COMBAT = 1_000;
    private static final int PRIORITY_COMMAND = 900;
    private static final int PRIORITY_PICKUP = 800;
    private static final int PRIORITY_NETHER = 700;
    private static final int PRIORITY_CONSTRUCTION = 650;
    private static final int PRIORITY_PROJECT_START = 640;
    private static final int PRIORITY_FURNISHING = 600;
    private static final int PRIORITY_STATION = 550;
    private static final int PRIORITY_FOOD = 500;
    private static final int PRIORITY_INVENTORY_FALLBACK = 100;
    private static final int PRIORITY_RESOURCE_SELECTION = 50;
    private static final int PRIORITY_RESOURCE_MINING = 40;
    private static final int PRIORITY_EXPLORATION = 1;

    private NpcLiveDecisionOrchestrator() {
    }

    public static void tick(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now
    ) {
        NpcActionPipeline.Execution urgent = NpcActionPipeline.execute(
                new NpcActionPipeline.Stage("combat", PRIORITY_COMBAT,
                        () -> NpcCombatActionExecutor.execute(level, npc, profile, data, now)),
                new NpcActionPipeline.Stage("command", PRIORITY_COMMAND,
                        () -> NpcCommandActionExecutor.execute(level, npc, profile, data, now)),
                new NpcActionPipeline.Stage("pickup", PRIORITY_PICKUP,
                        () -> NpcPickupActionExecutor.execute(level, npc, profile, data, now))
        );
        if (urgent.handled()) return;

        NpcLiveGoalAvailability goals = NpcLiveGoalAvailability.capture(level, profile, now);
        boolean atHomeDimension = goals.atHomeDimension();
        boolean inventoryHasRoom = goals.inventoryHasRoom();
        NpcDecisionController.Decision goalDecision = NpcDecisionController.decide(
                profile, now, goals.candidates().toArray(new NpcDecisionController.Candidate[0]));
        if (NpcDecisionTrace.record(profile, goalDecision, now)) data.changed();
        String selectedTask = goalDecision.taskId();
        BlockPos[] resourceTarget = new BlockPos[1];

        NpcActionPipeline.execute(
                new NpcActionPipeline.Stage("nether_expedition", PRIORITY_NETHER,
                        () -> NpcNetherExpeditionActionExecutor.execute(
                                level, npc, profile, data, now, selectedTask)),
                new NpcActionPipeline.Stage("construction", PRIORITY_CONSTRUCTION, () -> {
                    boolean activeConstruction = "construction".equals(selectedTask) && atHomeDimension
                            && (NpcHouseBuilder.isConstructing(profile)
                            || NpcSettlementBuilder.isConstructing(profile));
                    return activeConstruction
                            ? NpcActionExecutor.executeConstructionTask(level, npc, profile, data, now)
                            : NpcActionPipeline.notHandled("no active construction project owns this tick");
                }),
                new NpcActionPipeline.Stage("construction_project", PRIORITY_PROJECT_START,
                        () -> NpcActionExecutor.executeConstructionProject(level, npc, profile, data, now,
                                selectedTask,
                                ("starter_home".equals(selectedTask) && goals.needsStarterHome())
                                        || ("house_upgrade".equals(selectedTask) && goals.needsHouseUpgrade())
                                        || ("facility_build".equals(selectedTask) && goals.needsFacility()))),
                new NpcActionPipeline.Stage("home_furnishing", PRIORITY_FURNISHING,
                        () -> NpcHomeFurnishingActionExecutor.execute(
                                level, npc, profile, data, now, selectedTask, goals.needsFurnishing())),
                new NpcActionPipeline.Stage("station_work", PRIORITY_STATION,
                        () -> NpcActionExecutor.executeStationTask(
                                level, npc, profile, data, now, selectedTask,
                                goals.stationWorksite(selectedTask), goals.stationEligible(selectedTask))),
                new NpcActionPipeline.Stage("food", PRIORITY_FOOD,
                        () -> NpcFoodActionExecutor.execute(
                                level, npc, profile, data, now, selectedTask, goals.needsFood())),
                new NpcActionPipeline.Stage("inventory_full", PRIORITY_INVENTORY_FALLBACK, () -> {
                    if (inventoryHasRoom) {
                        return NpcActionPipeline.notHandled("inventory still has room for resource drops");
                    }
                    npc.setTargetLog(null);
                    wanderNearby(level, npc, profile);
                    return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                            null, "inventory is full; exploring until space is available");
                }),
                new NpcActionPipeline.Stage("resource_selection", PRIORITY_RESOURCE_SELECTION, () -> {
                    NpcResourceTargetPlanner.Selection selection = NpcResourceTargetPlanner.select(
                            level, npc, profile, data, now, selectedTask);
                    if (selection.handled()) {
                        return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                                null, selection.reason());
                    }
                    resourceTarget[0] = selection.target();
                    if (resourceTarget[0] == null) {
                        wanderNearby(level, npc, profile);
                        return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                                null, selection.reason());
                    }
                    return NpcActionPipeline.notHandled("resource target selected; mining executor may claim it");
                }),
                new NpcActionPipeline.Stage("resource_mining", PRIORITY_RESOURCE_MINING,
                        () -> NpcResourceActionExecutor.execute(
                                level, npc, profile, data, now, selectedTask, resourceTarget[0])),
                new NpcActionPipeline.Stage("exploration", PRIORITY_EXPLORATION, () -> {
                    wanderNearby(level, npc, profile);
                    return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                            null, "no higher-priority action claimed the tick; exploration advanced");
                })
        );
    }

    private static void wanderNearby(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        NpcExplorationPlanner.tickLive(level, npc, profile);
    }
}
