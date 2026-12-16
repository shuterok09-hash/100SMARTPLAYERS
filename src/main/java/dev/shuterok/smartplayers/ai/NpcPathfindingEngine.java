package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcConstructionManager;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Server-side local navigation recovery for live NPCs.
 *
 * Vanilla PathNavigation remains the cheap first choice for ordinary movement. When a
 * route is blocked, this bounded A* planner searches nearby standable cells and can
 * schedule one safe natural-block break or one material-backed scaffold placement.
 * It never requests an unloaded chunk and never clears tracked player construction.
 */
public final class NpcPathfindingEngine {
    public enum NavigationResult {
        MOVING,
        ARRIVED,
        DEFERRED,
        BLOCKED
    }

    public enum Action {
        WALK,
        JUMP,
        DROP,
        BREAK,
        PLACE
    }

    public record RouteStep(BlockPos destination, Action action, BlockPos blockTarget) {
        public RouteStep {
            destination = destination == null ? null : destination.immutable();
            blockTarget = blockTarget == null ? null : blockTarget.immutable();
        }
    }

    private enum GoalMode {
        BLOCK,
        ENTITY,
        POSITION
    }

    private record QueueNode(BlockPos position, double cost, double estimate) {
    }

    private record Previous(BlockPos from, RouteStep step) {
    }

    private record SupportMaterial(String itemId, BlockState state) {
    }

    // Larger local repair radius plus route segmentation make long journeys recoverable
    // without asking Minecraft to load terrain that is not already naturally loaded.
    private static final int SEARCH_HORIZONTAL = 16;
    private static final int SEARCH_VERTICAL = 7;
    private static final int MAX_EXPANSIONS = 4_096;
    private static final int MAX_SEARCHES_PER_SERVER_TICK = 12;
    private static final int MAX_WAYPOINT_SEARCHES_PER_SERVER_TICK = 6;
    private static final int NAVIGATION_BREAK_WORK_TICKS = 3;
    private static long budgetTick = Long.MIN_VALUE;
    private static int searchesThisTick;
    private static long waypointBudgetTick = Long.MIN_VALUE;
    private static int waypointSearchesThisTick;

    private record Waypoint(BlockPos position) {
    }

    private static List<SupportMaterial> supportMaterials() {
        // Do not touch the Blocks registry from a class initializer: JUnit loads policy
        // classes before Minecraft's registries exist, while GameTests call this at runtime.
        return List.of(
                new SupportMaterial("minecraft:cobblestone", Blocks.COBBLESTONE.defaultBlockState()),
                new SupportMaterial("minecraft:stone", Blocks.STONE.defaultBlockState()),
                new SupportMaterial("minecraft:dirt", Blocks.DIRT.defaultBlockState()),
                new SupportMaterial("minecraft:oak_planks", Blocks.OAK_PLANKS.defaultBlockState()),
                new SupportMaterial("minecraft:netherrack", Blocks.NETHERRACK.defaultBlockState())
        );
    }

    private NpcPathfindingEngine() {
    }

    /**
     * A pickup is allowed to run only when no longer-running objective owns the NPC.
     * This prevents a nearby iron ingot from repeatedly stealing a committed tree/mining task.
     */
    public static boolean mayCollectItemsNow(NpcProfile profile) {
        if (profile == null) return false;
        String task = profile.activeTask == null ? "idle" : profile.activeTask;
        boolean emergencyFood = profile.hunger <= 65 && profile.totalFood() < 2;
        return "idle".equals(task) || "pickup".equals(task) || emergencyFood;
    }

    public static NavigationResult navigateToBlock(ServerLevel level, SmartPlayerEntity npc,
                                                   NpcProfile profile, BlockPos target, double speed) {
        if (level == null || npc == null || profile == null || target == null || !level.hasChunkAt(target)) {
            return NavigationResult.BLOCKED;
        }
        if (!target.equals(npc.getPathfindingGoal())) {
            npc.getNavigation().stop();
            npc.setPathfindingGoal(target);
        }
        if (isAtBlockWorksite(level, npc, target)) {
            npc.getNavigation().stop();
            npc.getLookControl().setLookAt(target.getX() + 0.5D, target.getY() + 0.5D,
                    target.getZ() + 0.5D);
            return NavigationResult.ARRIVED;
        }
        return navigate(level, npc, profile, target, null, GoalMode.BLOCK, speed);
    }

    public static NavigationResult navigateToEntity(ServerLevel level, SmartPlayerEntity npc,
                                                     NpcProfile profile, ItemEntity target, double speed) {
        if (level == null || npc == null || profile == null || target == null
                || !target.isAlive() || target.getItem().isEmpty()) {
            return NavigationResult.BLOCKED;
        }
        if (!target.blockPosition().equals(npc.getPathfindingGoal())) {
            npc.getNavigation().stop();
            npc.setPathfindingGoal(target.blockPosition());
        }
        if (target.distanceToSqr(npc) <= 2.25D) {
            npc.getNavigation().stop();
            npc.getLookControl().setLookAt(target.getX(), target.getY() + 0.2D, target.getZ());
            return NavigationResult.ARRIVED;
        }
        return navigate(level, npc, profile, target.blockPosition(),
                target.position(), GoalMode.ENTITY, speed);
    }

    /**
     * Route planning for houses, workstations, guard points and follow commands.
     * Nearby goals use local A* recovery; distant goals use bounded, reachable waypoint
     * segments so a long trip can continue as naturally loaded terrain becomes available.
     */
    public static NavigationResult navigateToPosition(ServerLevel level, SmartPlayerEntity npc,
                                                       NpcProfile profile, BlockPos target, double speed) {
        if (level == null || npc == null || profile == null || target == null) {
            return NavigationResult.BLOCKED;
        }
        if (!target.equals(npc.getPathfindingGoal())) {
            npc.getNavigation().stop();
            npc.setPathfindingGoal(target);
        }
        double distance = npc.distanceToSqr(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D);
        if (distance <= 2.25D) {
            npc.getNavigation().stop();
            npc.setNavigationWatchTarget(target);
            return NavigationResult.ARRIVED;
        }

        if (Math.abs(target.getX() - npc.blockPosition().getX()) > SEARCH_HORIZONTAL
                || Math.abs(target.getZ() - npc.blockPosition().getZ()) > SEARCH_HORIZONTAL
                || Math.abs(target.getY() - npc.blockPosition().getY()) > SEARCH_VERTICAL) {
            Path active = npc.getNavigation().getPath();
            if (active != null && !npc.getNavigation().isDone()) {
                // Watch the current segment, not the final objective. A legitimate detour
                // can temporarily increase distance to the final objective.
                BlockPos segmentGoal = npc.getNavigationWatchTarget();
                if (npc.isNavigationStuck(segmentGoal == null ? target : segmentGoal,
                        level.getGameTime())) {
                    npc.getNavigation().stop();
                    npc.resetNavigationProgress();
                } else {
                    return NavigationResult.MOVING;
                }
            }

            // Finish the current segment before selecting another. Each segment is
            // executed by our bounded local A*, not by a single long vanilla path.
            BlockPos segmentGoal = npc.getNavigationWatchTarget();
            if (segmentGoal != null && !segmentGoal.equals(target)) {
                double segmentDistance = npc.distanceToSqr(
                        segmentGoal.getX() + 0.5D, segmentGoal.getY(), segmentGoal.getZ() + 0.5D);
                if (segmentDistance <= 2.25D) {
                    npc.getNavigation().stop();
                    npc.setNavigationWatchTarget(target);
                } else {
                    return navigate(level, npc, profile, segmentGoal, null,
                            GoalMode.POSITION, speed, true);
                }
            }

            long now = level.getGameTime();
            if (!takeWaypointBudget(now)) return NavigationResult.DEFERRED;

            // Prefer a complete vanilla route when the final destination is already loaded.
            if (level.hasChunkAt(target)) {
                Path direct = npc.getNavigation().createPath(target, 0);
                if (direct != null && direct.canReach()) {
                    npc.setNavigationWatchTarget(target);
                    if (npc.getNavigation().moveTo(direct, speed)) {
                        return NavigationResult.MOVING;
                    }
                }
            }

            // Pick a safe, loaded intermediate destination, then let local A* execute
            // the route one reachable step at a time. This also handles narrow caves,
            // terrain detours and cases where vanilla cannot construct a long Path.
            Waypoint waypoint = findForwardWaypoint(level, npc, target);
            if (waypoint == null) {
                return level.hasChunkAt(target)
                        ? NavigationResult.BLOCKED : NavigationResult.DEFERRED;
            }
            npc.setNavigationWatchTarget(waypoint.position());
            return navigate(level, npc, profile, waypoint.position(), null,
                    GoalMode.POSITION, speed, true);
        }
        return navigate(level, npc, profile, target, null, GoalMode.POSITION, speed);
    }

    private static NavigationResult navigate(ServerLevel level, SmartPlayerEntity npc,
                                              NpcProfile profile, BlockPos target,
                                              Vec3 entityPosition, GoalMode mode, double speed) {
        return navigate(level, npc, profile, target, entityPosition, mode, speed, false);
    }

    private static NavigationResult navigate(ServerLevel level, SmartPlayerEntity npc,
                                              NpcProfile profile, BlockPos target,
                                              Vec3 entityPosition, GoalMode mode, double speed,
                                              boolean preserveFinalGoal) {
        long now = level.getGameTime();
        npc.setNavigationWatchTarget(target);
        if (!preserveFinalGoal && !target.equals(npc.getPathfindingGoal())) {
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            npc.resetNavigationWork();
            npc.setPathfindingGoal(target);
        }

        Path active = npc.getNavigation().getPath();
        // SMART_PLAYER is MobCategory.MISC. Its navigation decisions are not guaranteed
        // to be advanced by the ordinary Mob AI movement step, so an accepted vanilla
        // Path may remain active forever. Stop stale paths and let the world-validated
        // local route controller advance one adjacent cell on server ticks.
        if (active != null && !npc.getNavigation().isDone()) {
            npc.getNavigation().stop();
        }
        if (npc.isNavigationStuck(target, now)) {
            profile.lastAction = "navigation blocked: no progress toward " + target
                    + " from " + npc.blockPosition() + " for 60 ticks";
            npc.getNavigation().stop();
            npc.clearValidatedNavigationTarget();
            npc.resetNavigationWork();
            return NavigationResult.BLOCKED;
        }

        if (!takeSearchBudget(now)) return NavigationResult.DEFERRED;
        RouteStep next = findFirstStep(level, npc, profile, target, entityPosition, mode);
        if (next == null) {
            profile.lastAction = "navigation blocked: local A* found no step from "
                    + npc.blockPosition() + " to " + target + " (" + mode + ")";
            return NavigationResult.BLOCKED;
        }

        // Walk and safe-drop edges are advanced by our collision-aware server-tick
        // controller, not vanilla PathNavigation. That is required for this MISC entity
        // type and also lets route retargeting take effect immediately.
        if ((next.action() == Action.WALK || next.action() == Action.DROP)
                && startValidatedAdjacentMove(level, npc, profile, next, speed)) {
            return NavigationResult.MOVING;
        }

        if (next.action() == Action.BREAK) {
            BlockPos obstacle = next.blockTarget();
            if (obstacle == null || !level.hasChunkAt(obstacle)
                    || !canBreakForNavigation(level, obstacle)) {
                profile.lastAction = "navigation blocked: unsafe or unloaded break target " + obstacle;
                npc.resetNavigationWork();
                return NavigationResult.BLOCKED;
            }
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            npc.getLookControl().setLookAt(obstacle.getX() + 0.5D,
                    obstacle.getY() + 0.5D, obstacle.getZ() + 0.5D);
            if (npc.incrementNavigationWorkTicks(obstacle) < NAVIGATION_BREAK_WORK_TICKS) {
                return NavigationResult.MOVING;
            }
            boolean removed = level.destroyBlock(obstacle, true);
            npc.resetNavigationWork();
            if (!removed) {
                profile.lastAction = "navigation blocked: Minecraft refused to clear natural obstacle " + obstacle;
                return NavigationResult.BLOCKED;
            }
            profile.lastAction = "cleared a safe natural obstacle to recover its route";
            SmartPlayersSavedData.get(level.getServer()).changed();
            return NavigationResult.MOVING;
        }

        if (next.action() == Action.PLACE) {
            if (next.blockTarget() == null
                    || !placeSupportBlock(level, npc, profile, next.blockTarget())) {
                profile.lastAction = "navigation blocked: could not place route support at " + next.blockTarget();
                return NavigationResult.BLOCKED;
            }
            return NavigationResult.MOVING;
        }

        npc.resetNavigationWork();
        BlockPos destination = next.destination();
        if (destination == null || !level.hasChunkAt(destination)) {
            profile.lastAction = "navigation blocked: local step is null or unloaded (" + destination + ")";
            return NavigationResult.BLOCKED;
        }
        // Reuse the exact reachable Path checked for this A* step. The coordinate
        // overload rebuilds a second Path and can reject a valid adjacent step even
        // when createPath(destination) has already returned a reachable two-node route.
        Path localPath = npc.getNavigation().createPath(destination, 0);
        if (localPath == null || !localPath.canReach()) {
            if (startValidatedAdjacentMove(level, npc, profile, next, speed)) {
                return NavigationResult.MOVING;
            }
            profile.lastAction = "navigation blocked: vanilla PathNavigation could not build a reachable Path "
                    + "for local A* step " + destination + " from " + npc.blockPosition()
                    + "; candidatePath=" + (localPath == null ? "null"
                            : "nodes=" + localPath.getNodeCount() + ",reachable=" + localPath.canReach());
            return NavigationResult.BLOCKED;
        }
        boolean started = npc.getNavigation().moveTo(localPath, speed);
        if (!started) {
            if (startValidatedAdjacentMove(level, npc, profile, next, speed)) {
                return NavigationResult.MOVING;
            }
            profile.lastAction = "navigation blocked: vanilla PathNavigation rejected checked Path "
                    + "for local A* step " + destination + " from " + npc.blockPosition()
                    + "; nodes=" + localPath.getNodeCount()
                    + ",reachable=" + localPath.canReach()
                    + ",nextNode=" + localPath.getNextNodeIndex();
            npc.getNavigation().stop();
            return NavigationResult.BLOCKED;
        }
        return NavigationResult.MOVING;
    }

    /**
     * Vanilla pathfinding can return null for a one-cell local step even after our
     * world-backed A* has proven that the adjacent destination is safe and standable.
     * In that narrow case, use vanilla MoveControl for the already-validated edge;
     * never use this fallback for break/place actions or non-adjacent destinations.
     */
    private static boolean startValidatedAdjacentMove(ServerLevel level, SmartPlayerEntity npc,
                                                       NpcProfile profile, RouteStep step, double speed) {
        BlockPos destination = step.destination();
        if (destination == null || !level.hasChunkAt(destination) || !isStandable(level, destination)) {
            return false;
        }
        BlockPos current = npc.blockPosition();
        int horizontal = Math.abs(destination.getX() - current.getX())
                + Math.abs(destination.getZ() - current.getZ());
        int vertical = destination.getY() - current.getY();
        if (horizontal != 1) return false;
        if (step.action() == Action.WALK && vertical != 0) return false;
        if (step.action() == Action.JUMP && vertical != 1) return false;
        if (step.action() == Action.DROP
                && (vertical >= 0 || vertical < -3 || !safeDropColumn(level, current, destination))) {
            return false;
        }
        if (step.action() != Action.WALK && step.action() != Action.JUMP && step.action() != Action.DROP) {
            return false;
        }

        npc.getNavigation().stop();
        npc.getLookControl().setLookAt(destination.getX() + 0.5D,
                destination.getY() + 0.1D, destination.getZ() + 0.5D);
        npc.setValidatedNavigationTarget(destination, speed);
        if (step.action() == Action.JUMP) npc.getJumpControl().jump();
        profile.lastAction = "navigation followed a validated adjacent " + step.action().name().toLowerCase()
                + " step after vanilla path creation returned no route";
        return true;
    }

    private static boolean takeSearchBudget(long now) {
        if (budgetTick != now) {
            budgetTick = now;
            searchesThisTick = 0;
        }
        if (searchesThisTick >= MAX_SEARCHES_PER_SERVER_TICK) return false;
        searchesThisTick++;
        return true;
    }

    private static boolean takeWaypointBudget(long now) {
        if (waypointBudgetTick != now) {
            waypointBudgetTick = now;
            waypointSearchesThisTick = 0;
        }
        if (waypointSearchesThisTick >= MAX_WAYPOINT_SEARCHES_PER_SERVER_TICK) return false;
        waypointSearchesThisTick++;
        return true;
    }

    /**
     * Finds a reachable forward segment using loaded terrain only. Candidate waypoints
     * must reduce distance to the final objective; the pathfinder never requests chunks.
     */
    private static Waypoint findForwardWaypoint(ServerLevel level, SmartPlayerEntity npc,
                                                 BlockPos target) {
        BlockPos origin = npc.blockPosition();
        double dx = target.getX() - origin.getX();
        double dz = target.getZ() - origin.getZ();
        double horizontalLength = Math.sqrt(dx * dx + dz * dz);
        if (horizontalLength < 1.0D) return null;

        double dirX = dx / horizontalLength;
        double dirZ = dz / horizontalLength;
        double currentDistance = Math.sqrt(npc.position().distanceToSqr(
                target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D));
        double bestScore = Double.NEGATIVE_INFINITY;
        Waypoint best = null;
        int[] radii = {8, SEARCH_HORIZONTAL - 2};
        int[] lateralOffsets = {-8, -4, 0, 4, 8};

        for (int radius : radii) {
            if (radius >= horizontalLength || radius <= 0) continue;
            double centerX = origin.getX() + dirX * radius;
            double centerZ = origin.getZ() + dirZ * radius;
            for (int lateral : lateralOffsets) {
                int x = (int) Math.round(centerX - dirZ * lateral);
                int z = (int) Math.round(centerZ + dirX * lateral);
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;

                BlockPos sameHeight = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(sameHeight)) continue;

                BlockPos[] candidates = {
                        sameHeight,
                        new BlockPos(x, level.getHeight(
                                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                                x, z), z)
                };
                for (BlockPos candidate : candidates) {
                    if (!isStandable(level, candidate)
                            || !level.getWorldBorder().isWithinBounds(candidate)) continue;
                    double candidateDistance = Math.sqrt(npc.position().distanceToSqr(
                            candidate.getX() + 0.5D, candidate.getY(), candidate.getZ() + 0.5D));
                    double progress = currentDistance - candidateDistance;
                    if (progress < 2.0D) continue;

                    double verticalCost = Math.abs(candidate.getY() - origin.getY()) * 1.8D;
                    double score = progress * 5.0D - verticalCost - Math.abs(lateral) * 0.35D;
                    if (score > bestScore) {
                        bestScore = score;
                        best = new Waypoint(candidate.immutable());
                    }
                }
            }
        }
        return best;
    }

    private static RouteStep findFirstStep(ServerLevel level, SmartPlayerEntity npc,
                                            NpcProfile profile, BlockPos target,
                                            Vec3 entityPosition, GoalMode mode) {
        List<RouteStep> route = findRoute(level, npc, profile, target, entityPosition, mode);
        return route.isEmpty() ? null : route.get(0);
    }

    private static List<RouteStep> findRoute(ServerLevel level, SmartPlayerEntity npc,
                                              NpcProfile profile, BlockPos target,
                                              Vec3 entityPosition, GoalMode mode) {
        BlockPos start = npc.blockPosition().immutable();
        Set<BlockPos> goals = buildGoals(level, target, entityPosition, mode);
        if (goals.isEmpty() || goals.contains(start)) return List.of();

        int minX = start.getX() - SEARCH_HORIZONTAL;
        int maxX = start.getX() + SEARCH_HORIZONTAL;
        int minZ = start.getZ() - SEARCH_HORIZONTAL;
        int maxZ = start.getZ() + SEARCH_HORIZONTAL;
        int minY = Math.max(level.getMinY() + 1, start.getY() - SEARCH_VERTICAL);
        int maxY = Math.min(level.getMaxY() - 2, start.getY() + SEARCH_VERTICAL);

        PriorityQueue<QueueNode> open = new PriorityQueue<>(
                Comparator.comparingDouble(QueueNode::estimate).thenComparingDouble(QueueNode::cost));
        Map<BlockPos, Double> bestCost = new HashMap<>();
        Map<BlockPos, Previous> previous = new HashMap<>();
        bestCost.put(start, 0.0D);
        open.add(new QueueNode(start, 0.0D, heuristic(start, target, mode)));

        BlockPos reached = null;
        int expansions = 0;
        while (!open.isEmpty() && expansions < MAX_EXPANSIONS) {
            QueueNode current = open.poll();
            double recorded = bestCost.getOrDefault(current.position(), Double.MAX_VALUE);
            if (current.cost() > recorded + 0.001D) continue;
            if (goals.contains(current.position())) {
                reached = current.position();
                break;
            }
            expansions++;

            for (RouteStep edge : transitions(level, npc, profile, current.position())) {
                BlockPos destination = edge.destination();
                if (destination == null || destination.getX() < minX || destination.getX() > maxX
                        || destination.getZ() < minZ || destination.getZ() > maxZ
                        || destination.getY() < minY || destination.getY() > maxY
                        || !level.hasChunkAt(destination)) continue;
                double nextCost = current.cost() + actionCost(edge.action());
                if (nextCost >= bestCost.getOrDefault(destination, Double.MAX_VALUE)) continue;
                bestCost.put(destination, nextCost);
                previous.put(destination, new Previous(current.position(), edge));
                open.add(new QueueNode(destination, nextCost,
                        nextCost + heuristic(destination, target, mode)));
            }
        }

        if (reached == null) return List.of();
        List<RouteStep> reversed = new ArrayList<>();
        BlockPos cursor = reached;
        while (!cursor.equals(start)) {
            Previous step = previous.get(cursor);
            if (step == null) return List.of();
            reversed.add(step.step());
            cursor = step.from();
        }
        Collections.reverse(reversed);
        return List.copyOf(reversed);
    }

    private static Set<BlockPos> buildGoals(ServerLevel level, BlockPos target,
                                             Vec3 entityPosition, GoalMode mode) {
        Set<BlockPos> goals = new HashSet<>();
        boolean treeLog = mode == GoalMode.BLOCK && level.getBlockState(target).is(BlockTags.LOGS);
        int verticalRadius = mode == GoalMode.BLOCK ? 4 : 2;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -verticalRadius; dy <= verticalRadius; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockPos candidate = target.offset(dx, dy, dz);
                    if (!level.hasChunkAt(candidate)) continue;
                    boolean acceptable;
                    if (mode == GoalMode.BLOCK) {
                        // Logs can be felled from safe ground several blocks below the
                        // crown. Never stand on the target log itself: it will disappear
                        // during the work action and remove the NPC's own support.
                        boolean sideApproach = Math.abs(dx) + Math.abs(dz) == 1
                                && Math.abs(dy) <= 4;
                        boolean topApproach = !treeLog && dx == 0 && dz == 0 && dy == 1;
                        acceptable = (sideApproach || topApproach)
                                && canBecomeStandable(level, candidate, target);
                    } else {
                        if (!isStandable(level, candidate)) continue;
                        if (mode == GoalMode.ENTITY && entityPosition != null) {
                            acceptable = new Vec3(candidate.getX() + 0.5D,
                                    candidate.getY() + 0.35D, candidate.getZ() + 0.5D)
                                    .distanceToSqr(entityPosition) <= 3.25D;
                        } else {
                            acceptable = candidate.distToCenterSqr(target.getX() + 0.5D,
                                    target.getY(), target.getZ() + 0.5D) <= 2.25D;
                        }
                    }
                    if (acceptable) goals.add(candidate.immutable());
                }
            }
        }
        return goals;
    }

    private static boolean isAtBlockWorksite(ServerLevel level, SmartPlayerEntity npc, BlockPos target) {
        BlockPos feet = npc.blockPosition();
        int dx = feet.getX() - target.getX();
        int dy = feet.getY() - target.getY();
        int dz = feet.getZ() - target.getZ();
        boolean treeLog = level.getBlockState(target).is(BlockTags.LOGS);
        boolean sideApproach = Math.abs(dx) + Math.abs(dz) == 1 && Math.abs(dy) <= 4;
        boolean topApproach = !treeLog && dx == 0 && dz == 0 && dy == 1;
        return (sideApproach || topApproach) && canBecomeStandable(level, feet, target);
    }

    private static boolean canBecomeStandable(ServerLevel level, BlockPos feet, BlockPos target) {
        if (feet.equals(target) || feet.above().equals(target)
                || !isSafeFloor(level, feet.below())) return false;
        boolean feetClear = isClearCell(level, feet) || canBreakForNavigation(level, feet);
        boolean headClear = isClearCell(level, feet.above()) || canBreakForNavigation(level, feet.above());
        return feetClear && headClear;
    }

    private static List<RouteStep> transitions(ServerLevel level, SmartPlayerEntity npc,
                                                NpcProfile profile, BlockPos from) {
        List<RouteStep> result = new ArrayList<>(16);
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos same = from.relative(direction);
            addHorizontalStep(level, profile, result, same, Action.WALK);

            BlockPos up = same.above();
            if (isStandable(level, up)) {
                result.add(new RouteStep(up, Action.JUMP, null));
            } else if (isClearCell(level, up) && isClearCell(level, up.above())
                    && canPlaceSupport(level, profile, same)) {
                // Place a real block in the adjacent cell, then stand one block higher.
                result.add(new RouteStep(up, Action.PLACE, same));
            } else {
                BlockPos obstruction = firstClearableObstruction(level, up);
                if (isSafeFloor(level, up.below()) && obstruction != null) {
                    result.add(new RouteStep(up, Action.BREAK, obstruction));
                }
            }

            for (int drop = 1; drop <= 3; drop++) {
                BlockPos down = same.below(drop);
                if (isStandable(level, down) && safeDropColumn(level, same, down)) {
                    result.add(new RouteStep(down, Action.DROP, null));
                    break;
                }
            }
        }
        return result;
    }

    private static void addHorizontalStep(ServerLevel level, NpcProfile profile,
                                          List<RouteStep> result, BlockPos destination, Action action) {
        if (isStandable(level, destination)) {
            result.add(new RouteStep(destination, action, null));
            return;
        }
        if (!isClearCell(level, destination) || !isClearCell(level, destination.above())) {
            BlockPos obstruction = firstClearableObstruction(level, destination);
            if (isSafeFloor(level, destination.below()) && obstruction != null) {
                result.add(new RouteStep(destination, Action.BREAK, obstruction));
            }
            return;
        }
        if (canPlaceSupport(level, profile, destination.below())) {
            result.add(new RouteStep(destination, Action.PLACE, destination.below()));
        }
    }

    private static BlockPos firstClearableObstruction(ServerLevel level, BlockPos feet) {
        if (!isClearCell(level, feet) && canBreakForNavigation(level, feet)) return feet;
        BlockPos head = feet.above();
        if (!isClearCell(level, head) && canBreakForNavigation(level, head)) return head;
        return null;
    }

    /** Public live-cell validation used again on every movement tick after world changes. */
    public static boolean isSafeNavigationStep(ServerLevel level, BlockPos feet) {
        return level != null && feet != null && isStandable(level, feet);
    }

    private static boolean isStandable(ServerLevel level, BlockPos feet) {
        return level.hasChunkAt(feet) && level.hasChunkAt(feet.above())
                && level.hasChunkAt(feet.below())
                && isClearCell(level, feet) && isClearCell(level, feet.above())
                && isSafeFloor(level, feet.below());
    }

    private static boolean isClearCell(ServerLevel level, BlockPos position) {
        if (!level.hasChunkAt(position) || !level.getFluidState(position).isEmpty()) return false;
        BlockState state = level.getBlockState(position);
        if (isHazardousBlock(state)) return false;
        return state.isAir() || state.canBeReplaced()
                || state.getCollisionShape(level, position).isEmpty();
    }

    private static boolean isSafeFloor(ServerLevel level, BlockPos floor) {
        if (!level.hasChunkAt(floor) || !level.getFluidState(floor).isEmpty()) return false;
        BlockState state = level.getBlockState(floor);
        return state.isFaceSturdy(level, floor, Direction.UP)
                && !isHazardousBlock(state);
    }

    private static boolean safeDropColumn(ServerLevel level, BlockPos from, BlockPos landing) {
        for (int y = landing.getY() + 1; y <= from.getY() + 1; y++) {
            BlockPos cell = new BlockPos(landing.getX(), y, landing.getZ());
            if (!level.hasChunkAt(cell) || !level.getFluidState(cell).isEmpty()
                    || !isClearCell(level, cell)) return false;
        }
        return true;
    }

    public static boolean canBreakForNavigation(ServerLevel level, BlockPos position) {
        if (level == null || position == null || !level.hasChunkAt(position)
                || !level.getFluidState(position).isEmpty()
                || level.getBlockEntity(position) != null) return false;
        BlockState state = level.getBlockState(position);
        // Route repair must not expose the NPC to fire, powder snow, thorns or liquids.
        return !isHazardousBlock(state) && !touchesKnownFluid(level, position)
                && NpcConstructionManager.canClearNaturalBlock(level, position, state);
    }

    /** Hazards are shared by navigation and exploration so both systems reject the same cells. */
    public static boolean isHazardousBlock(BlockState state) {
        if (state == null) return false;
        return state.is(Blocks.LAVA)
                || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.POWDER_SNOW);
    }

    /** Check loaded neighbors only; navigation must never load chunks to inspect a route. */
    private static boolean touchesKnownFluid(ServerLevel level, BlockPos position) {
        for (Direction direction : Direction.values()) {
            BlockPos neighbor = position.relative(direction);
            if (level.hasChunkAt(neighbor) && !level.getFluidState(neighbor).isEmpty()) return true;
        }
        return false;
    }

    private static boolean canPlaceSupport(ServerLevel level, NpcProfile profile, BlockPos position) {
        if (position == null || !level.hasChunkAt(position) || !level.hasChunkAt(position.below())
                || !level.getWorldBorder().isWithinBounds(position)
                || !level.getFluidState(position).isEmpty()
                || !level.getBlockState(position).isAir()
                || !isSafeFloor(level, position.below())) return false;
        for (SupportMaterial material : supportMaterials()) {
            if (profile.countItem(material.itemId()) > 0) return true;
        }
        return false;
    }

    /**
     * Places one real support block from the NPC inventory. This method is public so
     * GameTests can verify material accounting and that scaffolding never floats unsupported.
     */
    public static boolean placeSupportBlock(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile, BlockPos position) {
        if (level == null || npc == null || profile == null || position == null
                || Math.abs(position.getX() - npc.blockPosition().getX()) > 1
                || Math.abs(position.getY() - npc.blockPosition().getY()) > 1
                || Math.abs(position.getZ() - npc.blockPosition().getZ()) > 1
                || !canPlaceSupport(level, profile, position)) return false;

        npc.getLookControl().setLookAt(position.getX() + 0.5D,
                position.getY() + 0.5D, position.getZ() + 0.5D);
        for (SupportMaterial material : supportMaterials()) {
            if (profile.countItem(material.itemId()) <= 0 || !profile.takeItem(material.itemId(), 1)) continue;
            if (level.setBlock(position, material.state(), 3)) {
                SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
                data.trackPlacedRewardBlock(level.dimension().identifier().toString(), position);
                data.changed();
                npc.resetNavigationWork();
                profile.lastAction = "placed " + material.itemId() + " as a safe route step";
                return true;
            }
            profile.addItem(material.itemId(), 1);
            return false;
        }
        return false;
    }

    private static double actionCost(Action action) {
        return switch (action) {
            case WALK -> 1.0D;
            case JUMP -> 1.35D;
            case DROP -> 1.8D;
            case BREAK -> 5.0D;
            case PLACE -> 5.8D;
        };
    }

    private static double heuristic(BlockPos position, BlockPos target, GoalMode mode) {
        int dx = Math.abs(position.getX() - target.getX());
        int dz = Math.abs(position.getZ() - target.getZ());
        int dy = Math.abs(position.getY() - target.getY());
        int horizontal = Math.max(0, dx + dz - (mode == GoalMode.ENTITY ? 1 : 2));
        // Every transition changes at most one horizontal cell and costs at least 1.
        // Jump/drop height is intentionally omitted: charging vertical distance at
        // 1.6 per block overestimates routes whose jump/drop transition is much cheaper,
        // breaking A*'s lower-bound property.
        return (double) horizontal;
    }

    /** Test-facing A* preview; it does not mutate the world or move the NPC. */
    public static RouteStep previewNextStep(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile, BlockPos target) {
        if (level == null || npc == null || profile == null || target == null) return null;
        return findFirstStep(level, npc, profile, target, null, GoalMode.BLOCK);
    }

    /** Full local route preview for world-backed regression tests; never moves the entity. */
    public static List<RouteStep> previewPathForTesting(ServerLevel level,
                                                         SmartPlayerEntity npc,
                                                         NpcProfile profile,
                                                         BlockPos target) {
        if (level == null || npc == null || profile == null || target == null) return List.of();
        return findRoute(level, npc, profile, target, null, GoalMode.POSITION);
    }

    /** Test-facing preview of one loaded-terrain segment toward an unloaded distant goal. */
    public static BlockPos previewForwardWaypointForTesting(ServerLevel level,
                                                              SmartPlayerEntity npc,
                                                              BlockPos target) {
        if (level == null || npc == null || target == null) return null;
        Waypoint waypoint = findForwardWaypoint(level, npc, target);
        return waypoint == null ? null : waypoint.position();
    }

    /** Exposes candidate rejection reasons for the real-server navigation GameTest. */
    public static String diagnoseForwardWaypointsForTesting(ServerLevel level,
                                                              SmartPlayerEntity npc,
                                                              BlockPos target) {
        if (level == null || npc == null || target == null) return "null input";
        BlockPos origin = npc.blockPosition();
        double dx = target.getX() - origin.getX();
        double dz = target.getZ() - origin.getZ();
        double length = Math.sqrt(dx * dx + dz * dz);
        double currentDistance = Math.sqrt(npc.position().distanceToSqr(
                target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D));
        StringBuilder out = new StringBuilder("origin=").append(origin)
                .append(" dimension=").append(level.dimension().identifier())
                .append(" length=").append(length)
                .append(" currentDistance=").append(currentDistance);
        if (length < 1.0D) return out.append(" too-short").toString();
        double dirX = dx / length, dirZ = dz / length;
        for (int radius : new int[]{8, SEARCH_HORIZONTAL - 2}) {
            if (radius >= length || radius <= 0) continue;
            for (int lateral : new int[]{-8, -4, 0, 4, 8}) {
                int x = (int) Math.round(origin.getX() + dirX * radius - dirZ * lateral);
                int z = (int) Math.round(origin.getZ() + dirZ * radius + dirX * lateral);
                BlockPos candidate = new BlockPos(x, origin.getY(), z);
                double candidateDistance = Math.sqrt(npc.position().distanceToSqr(
                        x + 0.5D, candidate.getY(), z + 0.5D));
                out.append(" [r=").append(radius).append(",l=").append(lateral)
                        .append(",p=").append(candidate)
                        .append(",bounds=").append(NpcDimensionPolicy.withinTravelBounds(
                                level.dimension().identifier().toString(), x, z))
                        .append(",loaded=").append(level.hasChunkAt(candidate))
                        .append(",standable=").append(isStandable(level, candidate))
                        .append(",border=").append(level.getWorldBorder().isWithinBounds(candidate))
                        .append(",progress=").append(currentDistance - candidateDistance)
                        .append(",feet=").append(level.getBlockState(candidate))
                        .append(",head=").append(level.getBlockState(candidate.above()))
                        .append(",floor=").append(level.getBlockState(candidate.below()))
                        .append("]");
            }
        }
        return out.toString();
    }

    /** Test-facing preview of the first local-A* step toward a position goal. */
    public static RouteStep previewPositionStepForTesting(ServerLevel level,
                                                           SmartPlayerEntity npc,
                                                           NpcProfile profile,
                                                           BlockPos target) {
        if (level == null || npc == null || profile == null || target == null) return null;
        return findFirstStep(level, npc, profile, target, null, GoalMode.POSITION);
    }

    /** Test-facing wrapper for the same safe placement operation used by route execution. */
    public static boolean placeSupportForTesting(ServerLevel level, SmartPlayerEntity npc,
                                                 NpcProfile profile, BlockPos position) {
        return placeSupportBlock(level, npc, profile, position);
    }
}
