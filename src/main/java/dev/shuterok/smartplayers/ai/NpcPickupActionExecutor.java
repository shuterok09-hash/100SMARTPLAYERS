package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcItemPickupPolicy;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcSurvivalNeeds;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Handles item drops independently from strategic goal selection.
 *
 * It ranks only nearby entities, relies on the shared navigation engine for movement,
 * preserves component-bearing stacks, and consumes emergency food when the inventory
 * cannot accept it.
 */
public final class NpcPickupActionExecutor {
    private static final long SEARCH_INTERVAL = 20L;
    private static final long REJECTED_PICKUP_INTERVAL = 40L;
    private static final long TASK_TIMEOUT = 1_200L;
    private static final double SEARCH_RADIUS = 9.0D;
    private static final double MAX_TARGET_DISTANCE_SQUARED = 144.0D;
    private static final double PICKUP_DISTANCE_SQUARED = 2.25D;

    private NpcPickupActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now
    ) {
        if (level == null || npc == null || profile == null || data == null
                || !NpcPathfindingEngine.mayCollectItemsNow(profile)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "ground pickup is not available");
        }

        if (!collectOrApproach(level, npc, profile, data, now)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "no viable ground item pickup was performed");
        }

        NpcTaskPlanner.activate(profile, "pickup", now);
        NpcTaskPlanner.renew(profile, now, TASK_TIMEOUT);
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                null, "ground pickup action advanced");
    }

    private static boolean collectOrApproach(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile, SmartPlayersSavedData data,
                                             long now) {
        ItemEntity target = npc.getPickupTarget();
        if (target != null && (!target.isAlive() || target.getItem().isEmpty()
                || target.distanceToSqr(npc) > MAX_TARGET_DISTANCE_SQUARED)) {
            npc.setPickupTarget(null);
            target = null;
        }

        if (target == null && now >= npc.getNextItemPickupSearch()) {
            npc.setNextItemPickupSearch(now + SEARCH_INTERVAL);
            ItemEntity best = null;
            double bestScore = -Double.MAX_VALUE;
            for (ItemEntity candidate : level.getEntitiesOfClass(ItemEntity.class,
                    npc.getBoundingBox().inflate(SEARCH_RADIUS),
                    entity -> entity.isAlive() && !entity.getItem().isEmpty()
                            && !NpcNetherExpedition.isBarterItem(profile, entity))) {
                ItemStack stack = candidate.getItem();
                String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                int score = NpcItemPickupPolicy.score(itemId, profile);
                boolean emergencyFood = profile.hunger <= 65 && NpcProfile.isFood(itemId);
                if (emergencyFood) score += 60;
                if (score < 24 || (!emergencyFood && !profile.canAddStack(candidate.getItem()))) continue;

                double itemDistance = npc.distanceToSqr(candidate);
                double rank = score * 0.1D - itemDistance;
                if (rank > bestScore) {
                    best = candidate;
                    bestScore = rank;
                }
            }
            npc.setPickupTarget(best);
            target = best;
        }

        if (target == null) return false;
        if (target.distanceToSqr(npc) > PICKUP_DISTANCE_SQUARED) {
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToEntity(
                    level, npc, profile, target, 1.05D);
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                npc.setPickupTarget(null);
                npc.setNextItemPickupSearch(now + REJECTED_PICKUP_INTERVAL);
                return false;
            }
            profile.lastAction = "collecting dropped items";
            return true;
        }

        npc.resetNavigationProgress();
        ItemStack dropped = target.getItem();
        String itemId = BuiltInRegistries.ITEM.getKey(dropped.getItem()).toString();
        if (!profile.canAddStack(dropped) && NpcSurvivalNeeds.eatFoodItem(profile, itemId)) {
            npc.heal(NpcSurvivalNeeds.HEALTH_PER_MEAL);
            profile.health = Math.max(0, Math.min(20, Math.round(npc.getHealth())));
            dropped.shrink(1);
            if (dropped.isEmpty()) target.discard();
            else target.setItem(dropped);
            npc.setPickupTarget(null);
            npc.setNextItemPickupSearch(now + 10L);
            profile.lastAction = "ate " + itemId + " from the ground";
            data.changed();
            return true;
        }

        int requested = Math.min(dropped.getCount(), profile.inventoryRoomForItem(itemId));
        if (!dropped.getComponentsPatch().isEmpty() || dropped.isDamageableItem()) {
            String encoded = NpcStoredStack.encodeSingle(dropped);
            long richRoom = Math.max(0, NpcProfile.INVENTORY_SLOTS - profile.usedInventorySlots())
                    * (long) Math.max(1, dropped.getMaxStackSize());
            if (!encoded.isBlank() && profile.richInventory != null) {
                for (NpcStoredStack stored : profile.richInventory) {
                    if (stored != null && itemId.equals(stored.itemId) && encoded.equals(stored.stackData)) {
                        richRoom += Math.max(0, Math.min(dropped.getMaxStackSize(), stored.maxStackSize)
                                - stored.count);
                    }
                }
            }
            requested = (int) Math.min(dropped.getCount(), richRoom);
        }

        ItemStack collectedStack = dropped.copy();
        collectedStack.setCount(requested);
        int collected = profile.addStack(collectedStack);
        if (collected <= 0) {
            npc.setPickupTarget(null);
            return false;
        }

        ItemStack remainder = dropped.copy();
        remainder.shrink(collected);
        if (remainder.isEmpty()) target.discard();
        else target.setItem(remainder);
        npc.setPickupTarget(null);
        npc.setNextItemPickupSearch(now + 10L);
        profile.lastAction = "picked up " + collected + " " + itemId;
        data.changed();
        return true;
    }
}
