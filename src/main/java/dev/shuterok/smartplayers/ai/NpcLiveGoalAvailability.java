package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcEnchantingProgression;
import dev.shuterok.smartplayers.sim.NpcEquipmentProgression;
import dev.shuterok.smartplayers.sim.NpcFurnaceProcessing;
import dev.shuterok.smartplayers.sim.NpcHomeFurnishing;
import dev.shuterok.smartplayers.sim.NpcHouseBuilder;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import dev.shuterok.smartplayers.ai.NpcStableManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.List;

/**
 * Immutable snapshot of which live-world goals are feasible right now.
 *
 * The collector contains world/profile availability checks, while the decision controller
 * remains responsible for ranking the resulting candidates.
 */
public record NpcLiveGoalAvailability(
        boolean atHomeDimension,
        boolean needsFood,
        boolean needsStarterHome,
        boolean needsFurnishing,
        boolean needsHouseUpgrade,
        boolean needsFacility,
        boolean needsEnchanting,
        boolean needsEquipmentWork,
        boolean needsSmelting,
        boolean needsCrafting,
        boolean needsStable,
        boolean inventoryHasRoom,
        BlockPos enchantingWork,
        BlockPos equipmentWork,
        BlockPos furnaceWork,
        BlockPos craftingWork,
        BlockPos stableWork,
        List<NpcDecisionController.Candidate> candidates
) {
    public NpcLiveGoalAvailability {
        enchantingWork = immutable(enchantingWork);
        equipmentWork = immutable(equipmentWork);
        furnaceWork = immutable(furnaceWork);
        craftingWork = immutable(craftingWork);
        stableWork = immutable(stableWork);
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    public static NpcLiveGoalAvailability capture(ServerLevel level, NpcProfile profile, long now) {
        if (level == null || profile == null) {
            return new NpcLiveGoalAvailability(false, false, false, false, false, false,
                    false, false, false, false, false, false,
                    null, null, null, null, null, List.of());
        }

        boolean atHomeDimension = NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                level.dimension().identifier().toString());
        int foodReserve = "farmer".equals(profile.profession) ? 4 : 2;
        int foodThreshold = "farmer".equals(profile.profession) ? 80 : 65;
        boolean needsFood = profile.hunger < foodThreshold && profile.totalFood() < foodReserve;
        boolean needsStarterHome = atHomeDimension && !profile.homeBuilt && !profile.virtualHomePending
                && now >= profile.nextHomeBuildAttempt
                && NpcHouseBuilder.nextAffordableTier(profile) == 1;
        boolean needsFurnishing = atHomeDimension && NpcHomeFurnishing.canProgress(profile);
        boolean needsHouseUpgrade = atHomeDimension && profile.homeFurnished && !profile.virtualHomePending
                && NpcHouseBuilder.nextAffordableTier(profile) > 0;
        boolean needsFacility = atHomeDimension && profile.homeBuilt && profile.homeFurnished
                && !profile.virtualHomePending && !NpcSettlementBuilder.nextFacilityId(profile).isBlank();

        BlockPos enchantingWork = NpcEnchantingProgression.workPosition(profile);
        boolean needsEnchanting = atHomeDimension
                && NpcEnchantingProgression.canEnchant(profile, level.registryAccess())
                && enchantingWork != null && level.hasChunkAt(enchantingWork);
        BlockPos equipmentWork = NpcEquipmentProgression.workPosition(profile);
        boolean needsEquipmentWork = atHomeDimension && equipmentWork != null
                && level.hasChunkAt(equipmentWork) && NpcEquipmentProgression.canProgress(level, profile);
        BlockPos furnaceWork = NpcFurnaceProcessing.workPosition(level, profile);
        boolean needsSmelting = atHomeDimension && profile.homeFurnished
                && furnaceWork != null && level.hasChunkAt(furnaceWork)
                && NpcFurnaceProcessing.canProgress(level, profile);
        BlockPos craftingWork = NpcRecipeCrafting.workPosition(profile);
        boolean needsCrafting = atHomeDimension && craftingWork != null
                && level.hasChunkAt(craftingWork) && NpcRecipeCrafting.canProgress(level, profile);
        BlockPos stableWork = NpcStableManager.workPosition(profile);
        boolean needsStable = atHomeDimension && stableWork != null
                && level.hasChunkAt(stableWork) && NpcStableManager.canWork(level, profile);
        boolean inventoryHasRoom = profile.hasInventorySpace();

        List<NpcDecisionController.Candidate> candidates = List.of(
                new NpcDecisionController.Candidate("food", needsFood ? (profile.hunger <= 20 ? 160 : 92) : -1),
                new NpcDecisionController.Candidate("nether_expedition",
                        NpcNetherExpedition.needsExecution(level, profile) ? 138 : -1),
                new NpcDecisionController.Candidate("construction",
                        atHomeDimension && (NpcHouseBuilder.isConstructing(profile)
                                || NpcSettlementBuilder.isConstructing(profile)) ? 100 : -1),
                new NpcDecisionController.Candidate("starter_home", needsStarterHome ? 94 : -1),
                new NpcDecisionController.Candidate("home_furnishing", needsFurnishing ? 74 : -1),
                new NpcDecisionController.Candidate("house_upgrade", needsHouseUpgrade ? 56 : -1),
                new NpcDecisionController.Candidate("smelting", needsSmelting ? 72 : -1),
                new NpcDecisionController.Candidate("strategic_progression",
                        NpcStrategicPlanner.liveTaskPriority(level, profile)),
                new NpcDecisionController.Candidate("crafting", needsCrafting ? 70 : -1),
                new NpcDecisionController.Candidate("equipment_work", needsEquipmentWork ? 58 : -1),
                new NpcDecisionController.Candidate("enchanting", needsEnchanting ? 52 : -1),
                new NpcDecisionController.Candidate("facility_build", needsFacility ? 44 : -1),
                new NpcDecisionController.Candidate("stable", needsStable ? 38 : -1),
                new NpcDecisionController.Candidate("resource_gather", inventoryHasRoom ? 34 : -1),
                new NpcDecisionController.Candidate("explore", 1)
        );

        return new NpcLiveGoalAvailability(atHomeDimension, needsFood, needsStarterHome,
                needsFurnishing, needsHouseUpgrade, needsFacility, needsEnchanting,
                needsEquipmentWork, needsSmelting, needsCrafting, needsStable, inventoryHasRoom,
                enchantingWork, equipmentWork, furnaceWork, craftingWork, stableWork, candidates);
    }

    public BlockPos stationWorksite(String taskId) {
        return switch (taskId) {
            case "stable" -> stableWork;
            case "crafting" -> craftingWork;
            case "smelting" -> furnaceWork;
            case "equipment_work" -> equipmentWork;
            case "enchanting" -> enchantingWork;
            default -> null;
        };
    }

    public boolean stationEligible(String taskId) {
        return switch (taskId) {
            case "stable" -> needsStable;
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
