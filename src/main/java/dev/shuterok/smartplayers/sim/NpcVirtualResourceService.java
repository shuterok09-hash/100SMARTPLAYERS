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
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Profile-only resource actions available to NPCs when their chunks are unloaded.
 *
 * Every abstract harvest is charged to the same regional resource ledger as physical
 * harvesting, inventory capacity is respected, and the same recipes/tool progression
 * are used when the NPC returns to a live world.
 */
public final class NpcVirtualResourceService {
    private NpcVirtualResourceService() {
    }

    public static boolean simulateVirtualFoodWork(NpcProfile profile, RandomSource random,
                                                       long now, SmartPlayersSavedData data,
                                                       boolean urgent) {
        if (!NpcSurvivalGoalPolicy.needsFood(profile)) return false;
        if (!urgent && random.nextInt(100) >= 65) return false;

        String food = NpcBiomeResources.forageFoodForBiome(profile.biomeId, random);
        boolean canStoreForage = !food.isBlank() && profile.canAddItem(food, 1);
        if (!food.isBlank() && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
            if (canStoreForage) profile.addItem(food, 1);
            else {
                NpcSurvivalNeeds.eatFoodItem(profile, food);
                profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
            }
            profile.lastAction = canStoreForage
                    ? "foraged " + food + " in " + profile.biomeId
                    : "foraged and immediately ate " + food + " in " + profile.biomeId;
            return true;
        }

        // Every profession can hunt when foraging fails; hunter is only a preference.
        food = NpcBiomeResources.meatForBiome(profile.biomeId, random);
        boolean canStoreMeat = profile.canAddItem(food, 1);
        if (!NpcResourceLedger.harvest(data, profile, "food", 1, now)) return false;
        if (canStoreMeat) profile.addItem(food, 1);
        else {
            NpcSurvivalNeeds.eatFoodItem(profile, food);
            profile.health = Math.min(20, profile.health + NpcSurvivalNeeds.HEALTH_PER_MEAL);
        }
        profile.kills++;
        profile.coins = SmartPlayersSavedData.saturatingAdd(profile.coins, 2L, Long.MAX_VALUE / 2L);
        profile.lastAction = canStoreMeat
                ? "hunted " + food + " for food in " + profile.biomeId
                : "hunted and immediately ate " + food + " in " + profile.biomeId;
        if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
            NpcToolCrafting.damageTool(profile);
        }
        return true;
    }

    public static void simulateVirtualWork(NpcProfile profile, RandomSource random,
                                             long now, SmartPlayersSavedData data) {
        if (!profile.hasInventorySpace()) return;
        String biome = profile.biomeId == null ? "minecraft:plains" : profile.biomeId;

        if (NpcRecipeCrafting.needsSugarCane(profile)) {
            String cane = NpcBiomeResources.sugarCaneForBiome(biome);
            if (!cane.isBlank() && random.nextInt(100) < 40
                    && profile.canAddItem(cane, 3)
                    && NpcResourceLedger.harvest(data, profile, "farm", 1, now)) {
                profile.addItem(cane, 3);
                profile.lastAction = "gathered sugar cane for enchanting books while off-screen in " + biome;
                return;
            }
        }

        if (NpcRecipeCrafting.needsLeather(profile)
                && NpcBiomeResources.hasLeatherSourceForBiome(biome)
                && random.nextInt(100) < 25
                && profile.canAddItem("minecraft:leather", 1)
                && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
            profile.addItem("minecraft:leather", 1);
            profile.lastAction = "collected leather for enchanting books while off-screen in " + biome;
            return;
        }

        if ("farmer".equals(profile.profession)
                && profile.countItem("minecraft:wheat_seeds") == 0
                && profile.countItem("minecraft:carrot") == 0
                && profile.countItem("minecraft:potato") == 0
                && profile.countItem("minecraft:beetroot_seeds") == 0
                && random.nextInt(100) < 35
                && profile.canAddItem("minecraft:wheat_seeds", 1)
                && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
            profile.addItem("minecraft:wheat_seeds", 1);
            profile.lastAction = "foraged wheat seeds while off-screen";
            return;
        }

        if ("farmer".equals(profile.profession)
                && NpcSettlementBuilder.hasBuiltFacility(profile, "farmstead")
                && random.nextInt(100) < 45) {
            String crop = switch (random.nextInt(4)) {
                case 0 -> "minecraft:wheat";
                case 1 -> "minecraft:carrot";
                case 2 -> "minecraft:potato";
                default -> "minecraft:beetroot";
            };
            int cropAmount = 1 + random.nextInt(2);
            java.util.Map<String, Integer> output = new java.util.LinkedHashMap<>();
            output.put(crop, cropAmount);
            if ("minecraft:wheat".equals(crop)) output.put("minecraft:wheat_seeds", 1);
            if ("minecraft:beetroot".equals(crop)) output.put("minecraft:beetroot_seeds", 1);
            if (profile.canAddItems(output)
                    && NpcResourceLedger.harvest(data, profile, "farm", 1, now)) {
                output.forEach(profile::addItem);
                profile.lastAction = "harvested crops from the off-screen farmstead";
                return;
            }
        }

        if (NpcHomeFurnishing.needsWool(profile)) {
            String wool = NpcBiomeResources.sheepWoolForBiome(biome);
            if (!wool.isBlank() && NpcToolCrafting.ensureShears(profile)
                    && random.nextInt(100) < 40) {
                int amount = 1 + random.nextInt(3);
                if (profile.canAddItem(wool, amount)
                        && NpcResourceLedger.harvest(data, profile, "wool", amount, now)) {
                    profile.addItem(wool, amount);
                    profile.shearsDamage += amount;
                    if (profile.shearsDamage >= 238) {
                        profile.takeItem("minecraft:shears", 1);
                        profile.shearsDamage = 0;
                        profile.lastAction = "broke shears after gathering local sheep wool off-screen";
                    } else {
                        profile.lastAction = "gathered sheep wool in " + biome + " for a home bed";
                    }
                    return;
                }
            }
        }

        if (simulateVirtualFoodWork(profile, random, now, data, false)) return;

        if (random.nextInt(100) >= 42) return;

        if (NpcSettlementBuilder.needsConstructionStone(profile)
                && profile.equippedTool != null && profile.equippedTool.endsWith("_pickaxe")
                && random.nextInt(100) < 65) {
            int stone = 1 + random.nextInt(2);
            if (profile.canAddItem("minecraft:cobblestone", stone)
                    && NpcResourceLedger.harvest(data, profile, "stone", stone, now)) {
                profile.addItem("minecraft:cobblestone", stone);
                profile.lastAction = "quarried " + stone + " cobblestone for construction";
                NpcToolCrafting.damageTool(profile);
                return;
            }
        }

        if ("miner".equals(profile.profession)) {
            if (profile.equippedTool == null || !profile.equippedTool.endsWith("_pickaxe")) {
                String log = NpcBiomeResources.logForBiome(biome);
                if (!log.isBlank() && profile.canAddItem(log, 1)
                        && NpcResourceLedger.harvest(data, profile, "wood", 1, now)) {
                    profile.addItem(log, 1);
                    profile.coins = SmartPlayersSavedData.saturatingAdd(
                            profile.coins, NpcLootTable.coinReward(log), Long.MAX_VALUE / 2L);
                    profile.lastAction = "gathered " + log + " while off-screen";
                    NpcToolCrafting.damageTool(profile);
                } else {
                    String block = NpcBiomeResources.fallbackResourceForBiome(biome, random);
                    if (block.isBlank()) {
                        profile.lastAction = "scouting for wood in " + biome;
                    } else if (profile.canAddItem(block, 1)
                            && NpcResourceLedger.harvest(data, profile, "stone", 1, now)) {
                        profile.addItem(block, 1);
                        profile.lastAction = "collected " + block + " while off-screen";
                    } else {
                        profile.lastAction = "regional resources depleted or inventory is full in " + biome;
                    }
                }
            } else {
                String ore = NpcBiomeResources.oreForBiome(biome, profile.y, random);
                if (profile.canAddItem(ore, 1)
                        && NpcResourceLedger.harvest(data, profile, "ore", 1, now)) {
                    profile.addItem(ore, 1);
                    profile.coins = SmartPlayersSavedData.saturatingAdd(
                            profile.coins, oreReward(ore), Long.MAX_VALUE / 2L);
                    NpcExperienceProgression.grantForOreDrop(profile, ore, random);
                    profile.lastAction = "mined " + ore + " in " + biome;
                    NpcToolCrafting.damageTool(profile);
                } else {
                    profile.lastAction = "scouting for ore in " + biome;
                }
            }
            return;
        }

        if ("hunter".equals(profile.profession)) {
            String meat = NpcBiomeResources.meatForBiome(biome, random);
            if (profile.canAddItem(meat, 1)
                    && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
                profile.addItem(meat, 1);
                profile.coins = SmartPlayersSavedData.saturatingAdd(profile.coins, 2L, Long.MAX_VALUE / 2L);
                profile.lastAction = "hunted " + meat + " in " + biome;
                if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
                    NpcToolCrafting.damageTool(profile);
                }
            } else {
                profile.lastAction = "local hunting grounds are depleted or inventory is full in " + biome;
            }
            return;
        }

        if ("farmer".equals(profile.profession) && profile.hunger <= 80) {
            String food = NpcBiomeResources.forageFoodForBiome(biome, random);
            if (!food.isBlank() && profile.canAddItem(food, 1)
                    && NpcResourceLedger.harvest(data, profile, "food", 1, now)) {
                profile.addItem(food, 1);
                profile.lastAction = "gathered food " + food + " in " + biome;
                return;
            }
        }

        String log = NpcBiomeResources.logForBiome(biome);
        if (!log.isBlank()) {
            int amount = 1 + (random.nextInt(100) < 18 ? 1 : 0);
            if (profile.canAddItem(log, amount)
                    && NpcResourceLedger.harvest(data, profile, "wood", amount, now)) {
                profile.addItem(log, amount);
                profile.coins = SmartPlayersSavedData.saturatingAdd(
                        profile.coins, (long) amount * NpcLootTable.coinReward(log), Long.MAX_VALUE / 2L);
                profile.lastAction = "gathered " + log + " in " + biome;
                NpcToolCrafting.damageTool(profile);
                return;
            }
        }

        String block = NpcBiomeResources.fallbackResourceForBiome(biome, random);
        if (block.isBlank()) {
            profile.lastAction = "scouting for resources in " + biome;
            return;
        }
        if (profile.canAddItem(block, 1)
                && NpcResourceLedger.harvest(data, profile, "stone", 1, now)) {
            profile.addItem(block, 1);
            profile.lastAction = "collected " + block + " in " + biome;
        } else {
            profile.lastAction = "regional resources depleted or inventory is full in " + biome;
        }
    }

    private static int oreReward(String itemId) {
        if (itemId.contains("diamond")) return 20;
        if (itemId.contains("emerald")) return 18;
        if (itemId.contains("gold")) return 8;
        if (itemId.contains("iron")) return 5;
        if (itemId.contains("coal") || itemId.contains("copper")) return 2;
        return 1;
    }
}
