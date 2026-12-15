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
                new NpcDecisionController.Candidate("food", needsFood ? 125 : -1),
                new NpcDecisionController.Candidate("construction", constructionInProgress ? 105 : -1),
                new NpcDecisionController.Candidate("starter_home", needsStarterHome ? 94 : -1),
                new NpcDecisionController.Candidate("home_furnishing", needsFurnishing ? 82 : -1),
                new NpcDecisionController.Candidate("house_upgrade", needsHouseUpgrade ? 62 : -1),
                new NpcDecisionController.Candidate("smelting", needsSmelting ? 72 : -1),
                new NpcDecisionController.Candidate("strategic_progression",
                        chunkLoaded ? NpcStrategicPlanner.liveTaskPriority(level, profile)
                                : NpcStrategicPlanner.virtualTaskPriority(profile)),
                new NpcDecisionController.Candidate("crafting", needsCrafting ? 70 : -1),
                new NpcDecisionController.Candidate("equipment_work", needsEquipmentWork ? 58 : -1),
                new NpcDecisionController.Candidate("enchanting", needsEnchanting ? 52 : -1),
                new NpcDecisionController.Candidate("facility_build", needsFacility ? 48 : -1),
                new NpcDecisionController.Candidate("resource_gather", profile.hasInventorySpace() ? 34 : -1),
                new NpcDecisionController.Candidate("explore", 1)
        );

        return new NpcVirtualGoalAvailability(chunkLoaded, atHomeDimension, needsFood,
                needsStarterHome, needsFurnishing, needsHouseUpgrade, needsFacility,
                constructionInProgress, needsEnchanting, needsEquipmentWork, needsSmelting,
                needsCrafting, enchantingWork, equipmentWork, furnaceWork, craftingWork, candidates);
    }

    private static BlockPos immutable(BlockPos position) {
        return position == null ? null : position.immutable();
    }
}
