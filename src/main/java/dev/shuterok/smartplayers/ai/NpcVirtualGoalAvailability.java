package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcEquipmentProgression;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.List;

/**
 * Immutable feasibility snapshot for off-screen or partially loaded NPC decisions.
 *
 * It mirrors the live-world availability model but preserves virtual-only constraints:
 * unavailable chunks do not become workstation destinations and virtual strategic
 * progress uses the profile-only dependency planner.
 */
public record NpcVirtualGoalAvailability(
        boolean chunkLoaded,
        boolean atHomeDimension,
        boolean needsFood,
        boolean needsStarterHome,
        boolean needsFurnishing,
        boolean needsHouseUpgrade,
        boolean needsFacility,
        boolean constructionInProgress,
        boolean needsEnchanting,
        boolean needsEquipmentWork,
        boolean needsSmelting,
        boolean needsCrafting,
        BlockPos enchantingWork,
        BlockPos equipmentWork,
        BlockPos furnaceWork,
        BlockPos craftingWork,
        List<NpcDecisionController.Candidate> candidates
) {
    public NpcVirtualGoalAvailability {
        enchantingWork = immutable(enchantingWork);
        equipmentWork = immutable(equipmentWork);
        furnaceWork = immutable(furnaceWork);
        craftingWork = immutable(craftingWork);
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    public static NpcVirtualGoalAvailability capture(
            ServerLevel level, NpcProfile profile, long now, boolean chunkLoaded) {
        if (level == null || profile == null) {
            return new NpcVirtualGoalAvailability(false, false, false, false, false,
                    false, false, false, false, false, false, false,
                    null, null, null, null, List.of());
        }

        boolean atHomeDimension = NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                level.dimension().identifier().toString());
        boolean needsFood = NpcSurvivalGoalPolicy.needsFood(profile);
        boolean needsStarterHome = atHomeDimension && !profile.homeBuilt && !profile.virtualHomePending
                && now >= profile.nextHomeBuildAttempt
                && NpcHouseBuilder.nextAffordableTier(profile) == 1;
        boolean needsFurnishing = atHomeDimension && NpcHomeFurnishing.canProgress(profile);
        boolean needsHouseUpgrade = atHomeDimension && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0;
        boolean needsFacility = atHomeDimension && profile.homeBuilt && profile.homeFurnished
                && !profile.virtualHomePending && !NpcSettlementBuilder.nextFacilityId(profile).isBlank();
        boolean constructionInProgress = atHomeDimension
                && (NpcHouseBuilder.isConstructing(profile) || NpcSettlementBuilder.isConstructing(profile));

        BlockPos enchantingWork = NpcEnchantingProgression.workPosition(profile);
        boolean needsEnchanting = atHomeDimension && chunkLoaded
                && NpcEnchantingProgression.canEnchant(profile, level.registryAccess())
                && enchantingWork != null && level.hasChunkAt(enchantingWork);
        BlockPos equipmentWork = NpcEquipmentProgression.workPosition(profile);
        boolean needsEquipmentWork = atHomeDimension && chunkLoaded && equipmentWork != null
                && level.hasChunkAt(equipmentWork) && NpcEquipmentProgression.canProgress(level, profile);
        BlockPos furnaceWork = NpcHomeFurnishing.furnaceWorkPosition(profile);
        boolean needsSmelting = atHomeDimension && profile.homeFurnished && chunkLoaded
                && furnaceWork != null && level.hasChunkAt(furnaceWork)
                && NpcFurnaceProcessing.canProgress(level, profile);
        BlockPos craftingWork = NpcRecipeCrafting.workPosition(profile);
        boolean needsCrafting = atHomeDimension && profile.homeFurnished && chunkLoaded
                && craftingWork != null && level.hasChunkAt(craftingWork)
                && NpcRecipeCrafting.canProgress(level, profile);

        List<NpcDecisionController.Candidate> candidates = List.of(
                NpcGoalPriorityPolicy.candidate("food", needsFood, profile),
                NpcGoalPriorityPolicy.candidate("construction", constructionInProgress, profile),
                NpcGoalPriorityPolicy.candidate("starter_home", needsStarterHome, profile),
                NpcGoalPriorityPolicy.candidate("home_furnishing", needsFurnishing, profile),
                NpcGoalPriorityPolicy.candidate("house_upgrade", needsHouseUpgrade, profile),
                NpcGoalPriorityPolicy.candidate("smelting", needsSmelting, profile),
                new NpcDecisionController.Candidate("strategic_progression",
                        chunkLoaded ? NpcStrategicPlanner.liveTaskPriority(level, profile)
                                : NpcStrategicPlanner.virtualTaskPriority(profile)),
                NpcGoalPriorityPolicy.candidate("crafting", needsCrafting, profile),
                NpcGoalPriorityPolicy.candidate("equipment_work", needsEquipmentWork, profile),
                NpcGoalPriorityPolicy.candidate("enchanting", needsEnchanting, profile),
                NpcGoalPriorityPolicy.candidate("facility_build", needsFacility, profile),
                NpcGoalPriorityPolicy.candidate("resource_gather", profile.hasInventorySpace(), profile),
                NpcGoalPriorityPolicy.candidate("explore", true, profile)
        );

        return new NpcVirtualGoalAvailability(chunkLoaded, atHomeDimension, needsFood,
                needsStarterHome, needsFurnishing, needsHouseUpgrade, needsFacility,
                constructionInProgress, needsEnchanting, needsEquipmentWork, needsSmelting,
                needsCrafting, enchantingWork, equipmentWork, furnaceWork, craftingWork, candidates);
    }

    public BlockPos stationWorksite(String taskId) {
        return switch (taskId) {
            case "crafting" -> craftingWork;
            case "smelting" -> furnaceWork;
            case "equipment_work" -> equipmentWork;
            case "enchanting" -> enchantingWork;
            default -> null;
        };
    }

    public boolean stationEligible(String taskId) {
        return switch (taskId) {
            case "crafting" -> needsCrafting;
            case "smelting" -> needsSmelting;
            case "equipment_work" -> needsEquipmentWork;
            case "enchanting" -> needsEnchanting;
            default -> false;
        };
    }

    private static BlockPos immutable(BlockPos position) {
        return position == null ? null : position.immutable();
    }
}
