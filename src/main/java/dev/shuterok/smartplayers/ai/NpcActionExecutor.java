package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcEquipmentProgression;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import dev.shuterok.smartplayers.sim.NpcConstructionManager;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Executes bounded workstation actions selected by NpcDecisionController.
 *
 * The decision controller chooses WHAT the NPC should do; this class owns HOW a
 * workstation task advances: travel, arrival, progress, completion or failure.
 * No goal ranking is performed here.
 */
public final class NpcActionExecutor {
    private static final long DEFAULT_ACTION_TIMEOUT = 1_200L;
    private static final double ARRIVAL_DISTANCE_SQUARED = 4.0D;
    private static final double WORK_SPEED = 1.0D;

    private NpcActionExecutor() {
    }

    public enum Status {
        NOT_HANDLED,
        RUNNING,
        PROGRESSED,
        COMPLETED,
        FAILED
    }

    /**
     * Runtime contract for one workstation action. The contract is reconstructed from
     * persisted task state on each tick, so it remains safe across chunk unloads and saves.
     */
    public record ActionContract(
            String goalId,
            BlockPos worksite,
            long issuedAt,
            long deadlineAt,
            double arrivalDistanceSquared,
            double speed
    ) {
        public ActionContract {
            if (goalId == null || goalId.isBlank()) {
                throw new IllegalArgumentException("Action goal id must not be blank");
            }
            if (worksite == null) throw new IllegalArgumentException("Action worksite must not be null");
            if (deadlineAt < issuedAt) {
                throw new IllegalArgumentException("Action deadline cannot precede its issue tick");
            }
            if (!Double.isFinite(arrivalDistanceSquared) || arrivalDistanceSquared < 0.0D) {
                throw new IllegalArgumentException("Arrival distance must be finite and non-negative");
            }
            if (!Double.isFinite(speed) || speed <= 0.0D) {
                throw new IllegalArgumentException("Action speed must be finite and positive");
            }
            worksite = worksite.immutable();
        }

        public boolean expired(long now) {
            return now >= deadlineAt;
        }
    }

    public record Result(Status status, ActionContract contract, String reason) {
        public Result {
            status = status == null ? Status.NOT_HANDLED : status;
            reason = reason == null ? "" : reason;
        }

        public boolean handled() {
            return status != Status.NOT_HANDLED;
        }

        private static Result notHandled() {
            return new Result(Status.NOT_HANDLED, null, "goal is owned by another action executor");
        }
    }

    /**
     * Advance a station task selected for this tick. Returns NOT_HANDLED for all goals
     * outside this executor's responsibility so the brain can delegate them elsewhere.
     */
    public static Result executeStationTask(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String goalId,
            BlockPos worksite,
            boolean eligible
    ) {
        if (!isStationGoal(goalId) || !eligible) return Result.notHandled();
        if (level == null || npc == null || profile == null || data == null) {
            return new Result(Status.FAILED, null, "station action context is incomplete");
        }

        ActionContract contract = contractFor(profile, now, goalId, worksite);
        if (contract == null || !level.hasChunkAt(contract.worksite())) {
            fail(profile, data, now, failureReason(goalId));
            return new Result(Status.FAILED, contract, failureReason(goalId));
        }

        double distance = npc.distanceToSqr(
                contract.worksite().getX() + 0.5D,
                contract.worksite().getY(),
                contract.worksite().getZ() + 0.5D);

        if (distance > contract.arrivalDistanceSquared()) {
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, contract.worksite(), contract.speed());
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED
                    || npc.isNavigationStuck(contract.worksite(), now)) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                fail(profile, data, now, failureReason(goalId));
                return new Result(Status.FAILED, contract, failureReason(goalId));
            }

            NpcTaskPlanner.renew(profile, now, DEFAULT_ACTION_TIMEOUT);
            return new Result(Status.RUNNING, contract, "travelling to " + goalId + " worksite");
        }

        npc.getNavigation().stop();
        npc.resetNavigationProgress();
        boolean worked = performWork(level, profile, goalId);
        if (!worked) {
            fail(profile, data, now, "could not make progress at " + goalId + " worksite");
            return new Result(Status.FAILED, contract, "workstation action made no progress");
        }

        data.changed();
        if (completesInOneVisit(goalId)) {
            NpcTaskPlanner.complete(profile);
            return new Result(Status.COMPLETED, contract, goalId + " action completed");
        }

        NpcTaskPlanner.renew(profile, now, DEFAULT_ACTION_TIMEOUT);
        return new Result(Status.PROGRESSED, contract, goalId + " made progress; more work remains");
    }

    /**
     * Start a new construction project selected by the goal controller, then hand the
     * active blueprint to the common bounded construction executor.
     */
    public static Result executeConstructionProject(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String goalId,
            boolean eligible
    ) {
        if (!eligible || !("starter_home".equals(goalId) || "house_upgrade".equals(goalId)
                || "facility_build".equals(goalId))) {
            return Result.notHandled();
        }
        if (level == null || npc == null || profile == null || data == null) {
            return new Result(Status.FAILED, null, "construction project context is incomplete");
        }

        if ("starter_home".equals(goalId)) {
            boolean started = NpcHouseBuilder.buildNextLive(level, npc.blockPosition(), profile);
            if (started && NpcHouseBuilder.isConstructing(profile)) {
                // Starting the first house is a planning step. Begin travelling on the
                // following tick so the newly created blueprint gets a stable worksite
                // before the navigation watchdog starts observing it.
                NpcTaskPlanner.renew(profile, now, DEFAULT_ACTION_TIMEOUT);
                data.changed();
                return new Result(Status.PROGRESSED, null, "starter home construction started");
            }
            NpcTaskPlanner.fail(profile, now);
            data.changed();
            return new Result(Status.FAILED, null, "starter home construction could not be started");
        }

        if ("house_upgrade".equals(goalId)) {
            NpcHouseBuilder.buildNextLive(level, npc.blockPosition(), profile);
            return NpcHouseBuilder.isConstructing(profile)
                    ? executeConstructionTask(level, npc, profile, data, now)
                    : Result.notHandled();
        }

        NpcSettlementBuilder.buildNextLive(level, npc.blockPosition(), profile);
        return NpcSettlementBuilder.isConstructing(profile)
                ? executeConstructionTask(level, npc, profile, data, now)
                : Result.notHandled();
    }

    /**
     * Execute one bounded construction step for an active house or settlement project.
     * The builder owns blueprint rules; this executor owns travel and progress feedback.
     */
    public static Result executeConstructionTask(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now
    ) {
        if (level == null || npc == null || profile == null || data == null) {
            return new Result(Status.FAILED, null, "construction action context is incomplete");
        }

        boolean house = NpcHouseBuilder.isConstructing(profile);
        boolean settlement = NpcSettlementBuilder.isConstructing(profile);
        if (!house && !settlement) return Result.notHandled();

        BlockPos worksite = house
                ? NpcHouseBuilder.workPosition(profile)
                : NpcSettlementBuilder.workPosition(profile);
        ActionContract contract = contractFor(profile, now,
                house ? "house_construction" : "settlement_construction", worksite);
        if (contract == null || !level.hasChunkAt(contract.worksite())) {
            fail(profile, data, now, "construction worksite is unavailable");
            return new Result(Status.FAILED, contract, "construction worksite is unavailable");
        }

        double distance = npc.distanceToSqr(
                contract.worksite().getX() + 0.5D,
                contract.worksite().getY(),
                contract.worksite().getZ() + 0.5D);
        if (distance > contract.arrivalDistanceSquared()) {
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, contract.worksite(), contract.speed());
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED
                    || npc.isNavigationStuck(contract.worksite(), now)) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                fail(profile, data, now, "finding another approach to the construction site");
                return new Result(Status.FAILED, contract, "construction worksite is unreachable");
            }
            NpcTaskPlanner.renew(profile, now, DEFAULT_ACTION_TIMEOUT);
            return new Result(Status.RUNNING, contract, "travelling to construction worksite");
        }

        npc.getNavigation().stop();
        npc.resetNavigationProgress();
        int previousProgress = NpcConstructionManager.progress(profile);
        int previousClearingProgress = profile.constructionClearingProgress;
        String previousPhase = NpcConstructionManager.phase(profile);
        if (house) {
            NpcHouseBuilder.buildNextLive(level, npc.blockPosition(), profile);
        } else {
            NpcSettlementBuilder.buildNextLive(level, npc.blockPosition(), profile);
        }

        boolean progressed = previousProgress != NpcConstructionManager.progress(profile)
                || previousClearingProgress != profile.constructionClearingProgress
                || !previousPhase.equals(NpcConstructionManager.phase(profile));
        if (progressed) NpcTaskPlanner.renew(profile, now, DEFAULT_ACTION_TIMEOUT);
        data.changed();
        return new Result(progressed ? Status.PROGRESSED : Status.RUNNING,
                contract, progressed ? "construction advanced one bounded step"
                        : "construction is waiting for its next safe step");
    }

    private static ActionContract contractFor(NpcProfile profile, long now, String goalId, BlockPos worksite) {
        if (worksite == null) return null;
        long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
        long deadlineAt = profile.activeTaskDeadline > issuedAt
                ? profile.activeTaskDeadline : now + DEFAULT_ACTION_TIMEOUT;
        return new ActionContract(goalId, worksite, issuedAt, deadlineAt,
                ARRIVAL_DISTANCE_SQUARED, WORK_SPEED);
    }

    private static boolean isStationGoal(String goalId) {
        return "stable".equals(goalId) || "crafting".equals(goalId) || "smelting".equals(goalId)
                || "equipment_work".equals(goalId) || "enchanting".equals(goalId);
    }

    private static boolean performWork(ServerLevel level, NpcProfile profile, String goalId) {
        return switch (goalId) {
            case "stable" -> NpcStableManager.workAtStable(level, profile);
            case "crafting" -> NpcRecipeCrafting.workAtCraftingTable(level, profile);
            case "smelting" -> NpcFurnaceProcessing.workAtHomeFurnace(level, profile);
            case "equipment_work" -> NpcEquipmentProgression.workAtFacility(level, profile);
            case "enchanting" -> NpcEnchantingProgression.enchantAtFacility(level, profile);
            default -> false;
        };
    }

    private static boolean completesInOneVisit(String goalId) {
        return "stable".equals(goalId) || "equipment_work".equals(goalId) || "enchanting".equals(goalId);
    }

    private static void fail(NpcProfile profile, SmartPlayersSavedData data, long now, String reason) {
        NpcTaskPlanner.fail(profile, now);
        profile.lastAction = reason;
        data.changed();
    }

    private static String failureReason(String goalId) {
        return switch (goalId) {
            case "stable" -> "could not reach the animal stable";
            case "crafting" -> "could not reach the home crafting table";
            case "smelting" -> "could not reach the home furnace";
            case "equipment_work" -> "could not reach the smithy";
            case "enchanting" -> "could not reach the enchanting hall";
            default -> "could not reach workstation";
        };
    }
}
