package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.ai.NpcVirtualGoalAvailability;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Executes virtual/loaded construction, home furnishing and facility-build goals. */
public final class NpcVirtualConstructionActionExecutor {
    public record Result(
            boolean starterHomeAction,
            boolean starterHomeFailed,
            boolean constructionAction,
            boolean furnishingAction,
            boolean shelterAction,
            boolean facilityAction
    ) {
        public static Result idle() {
            return new Result(false, false, false, false, false, false);
        }
    }

    private NpcVirtualConstructionActionExecutor() {
    }

    public static Result execute(ServerLevel level, NpcProfile profile,
                                 NpcVirtualGoalAvailability goals, String selectedTask,
                                 BlockPos current, boolean chunkLoaded) {
        if (level == null || profile == null || goals == null || selectedTask == null) {
            return Result.idle();
        }

        boolean starterHomeAction = false;
        boolean starterHomeFailed = false;
        if ("starter_home".equals(selectedTask) && goals.needsStarterHome()) {
            starterHomeAction = chunkLoaded
                    ? NpcHouseBuilder.buildNextLive(level, current, profile)
                    : NpcHouseBuilder.planNextVirtual(profile);
            starterHomeFailed = !starterHomeAction;
        }

        boolean constructionAction = false;
        if ("construction".equals(selectedTask) && goals.constructionInProgress() && chunkLoaded) {
            int previousProgress = NpcConstructionManager.progress(profile);
            int previousClearingProgress = profile.constructionClearingProgress;
            String previousPhase = NpcConstructionManager.phase(profile);
            String previousAction = profile.lastAction;
            if (NpcConstructionManager.isHouse(profile)) {
                NpcHouseBuilder.buildNextLive(level, current, profile);
            } else {
                NpcSettlementBuilder.buildNextLive(level, current, profile);
            }
            constructionAction = previousProgress != NpcConstructionManager.progress(profile)
                    || previousClearingProgress != profile.constructionClearingProgress
                    || !previousPhase.equals(NpcConstructionManager.phase(profile))
                    || !java.util.Objects.equals(previousAction, profile.lastAction)
                    && (profile.lastAction.startsWith("clearing natural obstacles")
                    || profile.lastAction.startsWith("started block-by-block"));
        }

        boolean furnishingAction = false;
        if ("home_furnishing".equals(selectedTask)
                && profile.homeBuilt && !profile.virtualHomePending && !profile.homeFurnished) {
            furnishingAction = NpcHomeFurnishing.prepareNextItem(profile);
            BlockPos home = new BlockPos(profile.homeX, profile.homeY, profile.homeZ);
            if (!furnishingAction && chunkLoaded && level.hasChunkAt(home)
                    && current.distSqr(home) <= 64.0D
                    && NpcHomeFurnishing.hasPreparedFurniture(profile)) {
                furnishingAction = NpcHomeFurnishing.placeNext(level, profile);
            }
        }

        boolean shelterAction = false;
        if ("house_upgrade".equals(selectedTask) && goals.needsHouseUpgrade()
                && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0) {
            shelterAction = chunkLoaded
                    ? NpcHouseBuilder.buildNextLive(level, current, profile)
                    : NpcHouseBuilder.planNextVirtual(profile);
        }

        boolean facilityAction = false;
        if ("facility_build".equals(selectedTask) && goals.needsFacility() && !shelterAction
                && profile.homeBuilt && profile.homeFurnished && !profile.virtualHomePending) {
            facilityAction = chunkLoaded
                    ? NpcSettlementBuilder.buildNextLive(level, current, profile)
                    : NpcSettlementBuilder.planNextVirtual(profile);
        }

        return new Result(starterHomeAction, starterHomeFailed, constructionAction,
                furnishingAction, shelterAction, facilityAction);
    }
}
