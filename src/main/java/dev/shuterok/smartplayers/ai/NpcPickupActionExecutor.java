package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcItemPickupPolicy;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import dev.shuterok.smartplayers.sim.NpcSurvivalNeeds;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Handles item drops independently from strategic goal selection.
 *
 * It ranks nearby entities by usefulness, then checks a bounded shortlist with the
 * shared A* planner before committing to one. Component-bearing stacks are preserved,
 * barter items remain reserved for Nether expeditions, and emergency food can be eaten
 * when the inventory has no room.
 */
public final class NpcPickupActionExecutor {
    private static final long SEARCH_INTERVAL = 20L;
    private static final long REJECTED_PICKUP_INTERVAL = 40L;
    private static final long TASK_TIMEOUT = 1_200L;
    private static final double SEARCH_RADIUS = 9.0D;
    private static final double MAX_TARGET_DISTANCE_SQUARED = 144.0D;
    private static final double PICKUP_DISTANCE_SQUARED = 2.25D;
    private static final double PICKUP_SPEED = 1.05D;
    private static final int MAX_ROUTE_PREVIEWS_PER_TICK = 4;
    private static final double ROUTE_COST_WEIGHT = 0.25D;

    private record PickupCandidate(ItemEntity entity, String itemId,
                                  int utility, double distanceSquared) { }

    private record PickupSelection(ItemEntity target, boolean deferred) { }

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

        ItemEntity previousTarget = npc.getPickupTarget();
        if (!collectOrApproach(level, npc, profile, data, now)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "no viable ground item pickup was performed");
        }

        NpcTaskPlanner.activate(profile, "pickup", now);
        NpcTaskPlanner.renew(profile, now, TASK_TIMEOUT);
        data.changed();

        ItemEntity activeTarget = npc.getPickupTarget() != null
                ? npc.getPickupTarget() : previousTarget;
        NpcActionExecutor.ActionContract contract = null;
        if (activeTarget != null && activeTarget.isAlive()) {
            long issuedAt = profile.activeTaskSince > 0L ? profile.activeTaskSince : now;
            long deadlineAt = profile.activeTaskDeadline > issuedAt
                    ? profile.activeTaskDeadline : now + TASK_TIMEOUT;
            contract = new NpcActionExecutor.ActionContract("pickup",
                    activeTarget.blockPosition(), issuedAt, deadlineAt,
                    PICKUP_DISTANCE_SQUARED, PICKUP_SPEED);
        }

        boolean collected = npc.getPickupTarget() == null
                && (profile.lastAction.startsWith("picked up ")
                    || profile.lastAction.startsWith("ate "));
        return new NpcActionExecutor.Result(
                collected ? NpcActionExecutor.Status.PROGRESSED : NpcActionExecutor.Status.RUNNING,
                contract,
                collected ? "ground item collected" : "ground pickup action advanced");
    }

    private static boolean collectOrApproach(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile, SmartPlayersSavedData data,
                                             long now) {
        ItemEntity target = npc.getPickupTarget();
        if (target != null && (!target.isAlive() || target.getItem().isEmpty()
                || target.distanceToSqr(npc) > MAX_TARGET_DISTANCE_SQUARED
                || npc.isRejectedPickupTarget(target, now))) {
            npc.setPickupTarget(null);
            target = null;
        }

        if (target == null && now >= npc.getNextItemPickupSearch()) {
            npc.setNextItemPickupSearch(now + SEARCH_INTERVAL);
            PickupSelection selection = findBestReachablePickup(level, npc, profile, now);
            if (selection.deferred()) {
                profile.lastAction = "waiting for the shared A* preview budget before choosing a dropped item";
                return true;
            }
            target = selection.target();
            npc.setPickupTarget(target);
        }

        if (target == null) return false;
        if (target.distanceToSqr(npc) > PICKUP_DISTANCE_SQUARED) {
            NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToEntity(
                    level, npc, profile, target, PICKUP_SPEED);
            if (route == NpcPathfindingEngine.NavigationResult.BLOCKED) {
                npc.rejectPickupTarget(target, now + REJECTED_PICKUP_INTERVAL);
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                npc.setPickupTarget(null);
                npc.setNextItemPickupSearch(now + 1L);
                profile.lastAction = "skipped an unreachable dropped item and searched for another";
                return false;
            }
            if (route == NpcPathfindingEngine.NavigationResult.DEFERRED) {
                profile.lastAction = "waiting for the shared A* navigation budget while approaching dropped loot";
            } else {
                profile.lastAction = "collecting dropped items";
            }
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
        if (!dropped.isComponentsPatchEmpty() || dropped.isDamageableItem()) {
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
            npc.rejectPickupTarget(target, now + REJECTED_PICKUP_INTERVAL);
            npc.setPickupTarget(null);
            npc.setNextItemPickupSearch(now + REJECTED_PICKUP_INTERVAL);
            profile.lastAction = "could not fit a dropped item into the inventory";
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

    private static PickupSelection findBestReachablePickup(ServerLevel level, SmartPlayerEntity npc,
                                                           NpcProfile profile, long now) {
        List<PickupCandidate> candidates = new ArrayList<>();
        for (ItemEntity candidate : level.getEntitiesOfClass(ItemEntity.class,
                npc.getBoundingBox().inflate(SEARCH_RADIUS),
                entity -> entity.isAlive() && !entity.getItem().isEmpty()
                        && !NpcNetherExpedition.isBarterItem(profile, entity)
                        && !npc.isRejectedPickupTarget(entity, now))) {
            ItemStack stack = candidate.getItem();
            String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            int utility = NpcItemPickupPolicy.score(itemId, profile);
            boolean emergencyFood = NpcSurvivalGoalPolicy.needsFood(profile)
                    && NpcProfile.isFood(itemId);
            if (emergencyFood) utility += 60;
            if (utility < 24 || (!emergencyFood && !profile.canAddStack(stack))) continue;

            candidates.add(new PickupCandidate(candidate, itemId, utility,
                    npc.distanceToSqr(candidate)));
        }

        candidates.sort(Comparator
                .comparingDouble((PickupCandidate candidate) ->
                        candidate.utility() * 0.1D - candidate.distanceSquared()).reversed()
                .thenComparing(candidate -> candidate.entity().getUUID().toString()));

        ItemEntity best = null;
        double bestScore = -Double.MAX_VALUE;
        int checked = 0;
        for (PickupCandidate candidate : candidates) {
            if (candidate.distanceSquared() <= PICKUP_DISTANCE_SQUARED) {
                double directScore = candidate.utility() * 0.1D
                        - candidate.distanceSquared() * 0.1D;
                if (best == null || directScore > bestScore) {
                    best = candidate.entity();
                    bestScore = directScore;
                }
                continue;
            }

            if (checked >= MAX_ROUTE_PREVIEWS_PER_TICK) break;
            checked++;
            NpcPathfindingEngine.RoutePreviewResult preview =
                    NpcPathfindingEngine.previewEntityRouteResult(
                            level, npc, profile, candidate.entity());
            if (preview.deferred()) {
                return best == null
                        ? new PickupSelection(null, true)
                        : new PickupSelection(best, false);
            }
            if (!preview.reachable()) {
                npc.rejectPickupTarget(candidate.entity(), now + REJECTED_PICKUP_INTERVAL);
                continue;
            }

            double rank = candidate.utility() * 0.1D
                    - candidate.distanceSquared() * 0.1D
                    - preview.preview().totalCost() * ROUTE_COST_WEIGHT;
            if (best == null || rank > bestScore
                    || (Double.compare(rank, bestScore) == 0
                        && candidate.entity().getUUID().toString()
                        .compareTo(best.getUUID().toString()) < 0)) {
                best = candidate.entity();
                bestScore = rank;
            }
        }

        if (best != null) return new PickupSelection(best, false);
        if (checked < candidates.size()) return new PickupSelection(null, true);
        return new PickupSelection(null, false);
    }
}
