package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.SmartPlayersMod;
import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.ModEntities;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.ai.LiveNpcBrain;
import dev.shuterok.smartplayers.ai.NpcSurvivalGoalPolicy;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;
import dev.shuterok.smartplayers.market.NpcMarketplace;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Off-screen survival maintenance. Food is taken from mature crops/berries in loaded
 * chunks or later from abstract biome foraging while unloaded; hunger, health and
 * starvation are updated using the same survival rules as live NPCs.
 */
public final class NpcVirtualNeedsService {
    private NpcVirtualNeedsService() {
    }

    public static void advance(ServerLevel level, SmartPlayersSavedData data,
                                      NpcProfile profile, long now) {
        NpcSurvivalNeeds.advanceHunger(profile, now);
        if (NpcSurvivalGoalPolicy.needsFood(profile)) {
            gatherOfflineFood(level, profile, data, now);
        }

        String eaten = NpcSurvivalNeeds.consumeFood(profile);
        if (!eaten.isBlank()) {
            profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.lastAction = "ate " + eaten;
            data.changed();
        }

        int starvationDamage = NpcSurvivalNeeds.advanceStarvation(profile, now);
        if (starvationDamage > 0) {
            profile.health = Math.max(0, profile.health - starvationDamage);
            if (profile.health == 0) {
                data.markNpcDead(profile.uuid, "starvation", now);
                profile.lastAction = "died from starvation";
                data.changed();
            }
        }
    }

    private static boolean collectFoodOrEat(ServerLevel level, BlockPos position,
                                             NpcProfile profile, String itemId, int amount) {
        if (amount <= 0) return false;
        int remaining = amount;
        boolean ate = false;
        if (!profile.canAddItem(itemId, 1) && NpcSurvivalGoalPolicy.needsFood(profile)
                && NpcSurvivalNeeds.eatFoodItem(profile, itemId)) {
            profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.lastAction = "ate " + itemId + " from a nearby harvest";
            remaining--;
            ate = true;
        }
        if (remaining > 0) NpcLootCollection.collectOrDrop(level, position, profile, itemId, remaining);
        return ate;
    }

    private static void gatherOfflineFood(ServerLevel level, NpcProfile profile,
                                             SmartPlayersSavedData data, long now) {
        BlockPos origin = new BlockPos(profile.x, profile.y, profile.z);
        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                int x = profile.x + dx;
                int z = profile.z + dz;
                if (!level.hasChunkAt(new BlockPos(x, profile.y, z))) continue;
                for (int dy = -2; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, profile.y + dy, z);
                    BlockState state = level.getBlockState(candidate);
                    if (state.is(Blocks.SWEET_BERRY_BUSH)
                            && state.getValue(SweetBerryBushBlock.AGE) >= 2) {
                        int amount = state.getValue(SweetBerryBushBlock.AGE) == 3 ? 2 : 1;
                        level.setBlock(candidate, state.setValue(SweetBerryBushBlock.AGE, 1), 3);
                        NpcResourceLedger.recordPhysicalHarvest(data, profile, "food", 1, now);
                        boolean ate = collectFoodOrEat(level, candidate, profile,
                                "minecraft:sweet_berries", amount);
                        if (!ate) profile.lastAction = "foraged sweet berries";
                        return;
                    }

                    if (!(state.getBlock() instanceof CropBlock crop)
                            || state.getValue(CropBlock.AGE) < crop.getMaxAge()) continue;
                    String cropId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                    boolean ateDuringHarvest;
                    switch (cropId) {
                        case "carrots" -> ateDuringHarvest = collectFoodOrEat(
                                level, candidate, profile, "minecraft:carrot", 2);
                        case "potatoes" -> ateDuringHarvest = collectFoodOrEat(
                                level, candidate, profile, "minecraft:potato", 2);
                        case "beetroots" -> {
                            ateDuringHarvest = collectFoodOrEat(
                                    level, candidate, profile, "minecraft:beetroot", 1);
                            NpcLootCollection.collectOrDrop(
                                    level, candidate, profile, "minecraft:beetroot_seeds", 1);
                        }
                        case "wheat" -> {
                            ateDuringHarvest = false;
                            NpcLootCollection.collectOrDrop(level, candidate, profile, "minecraft:wheat", 1);
                            NpcLootCollection.collectOrDrop(level, candidate, profile, "minecraft:wheat_seeds", 1);
                        }
                        default -> {
                            continue;
                        }
                    }
                    level.setBlock(candidate, Blocks.AIR.defaultBlockState(), 3);
                    NpcResourceLedger.recordPhysicalHarvest(data, profile, "farm", 1, now);
                    NpcFarming.plantAt(level, candidate, profile);
                    if (profile.craftBreadFromWheat()) profile.lastAction = "crafted bread";
                    else if (!ateDuringHarvest) profile.lastAction = "harvested " + cropId;
                    return;
                }
            }
        }
    }
}
