package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcConstructionManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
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

    /**
     * Result of a budgeted route preview. A null preview with deferred=false means no
     * route was found; deferred=true means the shared per-tick A* budget was exhausted
     * and callers must retry without rejecting the target.
     */
    public record RoutePreviewResult(RoutePreview preview, boolean deferred) {
        public RoutePreviewResult {
            if (deferred && preview != null) {
                throw new IllegalArgumentException("A deferred preview cannot contain a route");
            }
        }

        public boolean reachable() {
            return preview != null;
        }
    }

    /** A* summary for target ranking; includes the cheapest real worksite and route cost. */
    public record RoutePreview(RouteStep firstStep, BlockPos worksite,
                               double totalCost, int expandedNodes) {
        public RoutePreview {
            if (firstStep == null) throw new IllegalArgumentException("First route step is required");
            if (worksite == null) throw new IllegalArgumentException("A reachable worksite is required");
            if (!Double.isFinite(totalCost) || totalCost < 0.0D) {
                throw new IllegalArgumentException("Route cost must be finite and non-negative");
            }
            if (expandedNodes < 0) throw new IllegalArgumentException("Expanded node count cannot be negative");
            worksite = worksite.immutable();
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

    private static final int SEARCH_HORIZONTAL = 12;
    private static final int SEARCH_VERTICAL = 5;
    private static final int MAX_EXPANSIONS = 1_440;
    private static final int MAX_SEARCHES_PER_SERVER_TICK = 12;
    private static final int MAX_ROUTE_PREVIEWS_PER_SERVER_TICK = 16;
    private static final int NAVIGATION_BREAK_WORK_TICKS = 3;
    private static long budgetTick = Long.MIN_VALUE;
    private static int searchesThisTick;
    private static long previewBudgetTick = Long.MIN_VALUE;
    private static int previewsThisTick;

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
     * Local route recovery for houses, workstations, guard points and follow commands.
     * Far-away travel is still delegated to vanilla navigation; local block actions are
     * used only when the target is close enough for a bounded search.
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
            return NavigationResult.ARRIVED;
        }

        if (Math.abs(target.getX() - npc.blockPosition().getX()) > SEARCH_HORIZONTAL
                || Math.abs(target.getZ() - npc.blockPosition().getZ()) > SEARCH_HORIZONTAL
                || Math.abs(target.getY() - npc.blockPosition().getY()) > SEARCH_VERTICAL) {
            Path existing = npc.getNavigation().getPath();
            if (existing != null && !npc.getNavigation().isDone()) {
                // A long-range vanilla path that keeps moving but never approaches its
                // destination must be abandoned, not blindly re-issued forever.
                BlockPos waypoint = existing.getNextNodePos();
                if (npc.isNavigationStuck(waypoint == null ? target : waypoint, level.getGameTime())) {
                    npc.getNavigation().stop();
                    return NavigationResult.BLOCKED;
                }
                return NavigationResult.MOVING;
            }
            boolean started = npc.getNavigation().moveTo(
                    target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, speed);
            return started ? NavigationResult.MOVING : NavigationResult.DEFERRED;
        }
        return navigate(level, npc, profile, target, null, GoalMode.POSITION, speed);
    }

    private static NavigationResult navigate(ServerLevel level, SmartPlayerEntity npc,
                                              NpcProfile profile, BlockPos target,
                                              Vec3 entityPosition, GoalMode mode, double speed) {
        long now = level.getGameTime();
        if (!target.equals(npc.getPathfindingGoal())) {
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            npc.resetNavigationWork();
            npc.setPathfindingGoal(target);
        }

        BlockPos customWaypoint = npc.getCustomNavigationWaypoint();
        if (customWaypoint != null && npc.blockPosition().equals(customWaypoint)) {
            npc.setCustomNavigationWaypoint(null);
            customWaypoint = null;
        }

        Path active = npc.getNavigation().getPath();
        // While following a multi-step detour, measure progress toward the next actual
        // path node rather than straight-line distance to the tree. If vanilla cannot
        // create a path for one verified A* edge, MoveControl follows that adjacent edge
        // directly and this separate waypoint keeps the same anti-oscillation watchdog.
        BlockPos progressWaypoint = target;
        if (active != null && !npc.getNavigation().isDone()) {
            BlockPos nextNode = active.getNextNodePos();
            if (nextNode != null) progressWaypoint = nextNode;
        } else if (customWaypoint != null) {
            progressWaypoint = customWaypoint;
        }
        if (npc.isNavigationStuck(progressWaypoint, now)) {
            npc.getNavigation().stop();
            npc.setCustomNavigationWaypoint(null);
            npc.resetNavigationWork();
            return NavigationResult.BLOCKED;
        }
        if (active != null && !npc.getNavigation().isDone()) {
            return NavigationResult.MOVING;
        }
        if (customWaypoint != null) {
            return NavigationResult.MOVING;
        }

        if (!takeSearchBudget(now)) return NavigationResult.DEFERRED;
        RouteStep next = findFirstStep(level, npc, profile, target, entityPosition, mode);
        if (next == null) return NavigationResult.BLOCKED;

        if (next.action() == Action.BREAK) {
            BlockPos obstacle = next.blockTarget();
            if (obstacle == null || !level.hasChunkAt(obstacle)
                    || !canBreakForNavigation(level, obstacle)) {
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
            if (!removed) return NavigationResult.BLOCKED;
            profile.lastAction = "cleared a safe natural obstacle to recover its route";
            SmartPlayersSavedData.get(level.getServer()).changed();
            return NavigationResult.MOVING;
        }

        if (next.action() == Action.PLACE) {
            if (next.blockTarget() == null
                    || !placeSupportBlock(level, npc, profile, next.blockTarget())) {
                return NavigationResult.BLOCKED;
            }
            return NavigationResult.MOVING;
        }

        npc.resetNavigationWork();
        BlockPos destination = next.destination();
        if (destination == null || !level.hasChunkAt(destination)) return NavigationResult.BLOCKED;
        boolean started = npc.getNavigation().moveTo(destination.getX() + 0.5D,
                destination.getY(), destination.getZ() + 0.5D, speed);
        if (!started) {
            // The custom A* planner has already validated this adjacent edge against
            // loaded blocks, fluids, floor support and clearance. Some vanilla
            // GroundPathNavigation implementations still refuse to create a path for
            // a single local step (notably in sparse/test chunks); do not discard a
            // verified route solely because the second pathfinder disagrees.
            npc.getNavigation().stop();
            npc.setCustomNavigationWaypoint(destination);
            if (next.action() == Action.JUMP) {
                npc.getJumpControl().jump();
            }
            npc.getMoveControl().setWantedPosition(destination.getX() + 0.5D,
                    destination.getY(), destination.getZ() + 0.5D, speed);
            profile.lastAction = "following a verified local A* step with direct movement control";
            return NavigationResult.MOVING;
        }
        return NavigationResult.MOVING;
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

    /**
     * Target-ranking previews use a separate, smaller budget. A diagnostic A* search must
     * never consume the slots reserved for real navigation steps already requested by NPCs.
     */
    private static boolean takePreviewBudget(long now) {
        if (previewBudgetTick != now) {
            previewBudgetTick = now;
            previewsThisTick = 0;
        }
        if (previewsThisTick >= MAX_ROUTE_PREVIEWS_PER_SERVER_TICK) return false;
        previewsThisTick++;
        return true;
    }

    private static RouteStep findFirstStep(ServerLevel level, SmartPlayerEntity npc,
                                            NpcProfile profile, BlockPos target,
                                            Vec3 entityPosition, GoalMode mode) {
        RoutePreview preview = findRoute(level, npc, profile, target, entityPosition, mode);
        return preview == null ? null : preview.firstStep();
    }

    private static RoutePreview findRoute(ServerLevel level, SmartPlayerEntity npc,
                                          NpcProfile profile, BlockPos target,
                                          Vec3 entityPosition, GoalMode mode) {
        BlockPos start = npc.blockPosition().immutable();
        Set<BlockPos> goals = buildGoals(level, target, entityPosition, mode);
        if (goals.isEmpty()) return null;
        if (goals.contains(start)) {
            return new RoutePreview(new RouteStep(start, Action.WALK, null), start, 0.0D, 0);
        }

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

        if (reached == null) return null;
        double totalCost = bestCost.getOrDefault(reached, Double.MAX_VALUE);
        BlockPos cursor = reached;
        Previous step = previous.get(cursor);
        while (step != null && !step.from().equals(start)) {
            cursor = step.from();
            step = previous.get(cursor);
        }
        return step == null ? null : new RoutePreview(step.step(), reached, totalCost, expansions);
    }

    private static Set<BlockPos> buildGoals(ServerLevel level, BlockPos target,
                                             Vec3 entityPosition, GoalMode mode) {
        Set<BlockPos> goals = new HashSet<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    BlockPos candidate = target.offset(dx, dy, dz);
                    if (!level.hasChunkAt(candidate)) continue;
                    boolean acceptable;
                    if (mode == GoalMode.BLOCK) {
                        // A harvesting goal must be an actual side approach (or a position
                        // on top of the block), not merely somewhere within 2.5 blocks.
                        // The final feet/head cells may be natural leaves/overgrowth: A*
                        // can reach them by clearing those cells before standing there.
                        boolean sideApproach = Math.abs(dx) + Math.abs(dz) == 1
                                && Math.abs(dy) <= 1;
                        boolean topApproach = dx == 0 && dz == 0 && dy == 1;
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
        boolean sideApproach = Math.abs(dx) + Math.abs(dz) == 1 && Math.abs(dy) <= 1;
        boolean topApproach = dx == 0 && dz == 0 && dy == 1;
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

    private static boolean isStandable(ServerLevel level, BlockPos feet) {
        return level.hasChunkAt(feet) && level.hasChunkAt(feet.above())
                && level.hasChunkAt(feet.below())
                && isClearCell(level, feet) && isClearCell(level, feet.above())
                && isSafeFloor(level, feet.below());
    }

    private static boolean isClearCell(ServerLevel level, BlockPos position) {
        if (!level.hasChunkAt(position) || !level.getFluidState(position).isEmpty()) return false;
        BlockState state = level.getBlockState(position);
        return state.isAir() || state.canBeReplaced()
                || state.getCollisionShape(level, position).isEmpty();
    }

    private static boolean isSafeFloor(ServerLevel level, BlockPos floor) {
        if (!level.hasChunkAt(floor) || !level.getFluidState(floor).isEmpty()) return false;
        BlockState state = level.getBlockState(floor);
        return state.isFaceSturdy(level, floor, Direction.UP)
                && !state.is(Blocks.MAGMA_BLOCK) && !state.is(Blocks.CAMPFIRE)
                && !state.is(Blocks.SOUL_CAMPFIRE) && !state.is(Blocks.CACTUS);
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
        return NpcConstructionManager.canClearNaturalBlock(level, position, state);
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
        // Keep the heuristic admissible: a one-block vertical transition costs at least
        // one JUMP action (1.35), so A* can compare actual route costs without overestimating.
        return horizontal + dy * 1.35D;
    }

    /** Test-facing A* preview; it does not mutate the world or move the NPC. */
    public static RouteStep previewNextStep(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile, BlockPos target) {
        RoutePreview preview = previewRoute(level, npc, profile, target);
        return preview == null ? null : preview.firstStep();
    }

    /**
     * Return the cheapest reachable worksite and its path cost for target ranking.
     * The preview only inspects loaded world state; it never moves the NPC or mutates blocks.
     */
    public static RoutePreviewResult previewRouteResult(ServerLevel level, SmartPlayerEntity npc,
                                                           NpcProfile profile, BlockPos target) {
        return previewRouteResult(level, npc, profile, target, GoalMode.BLOCK);
    }

    /** Preview the same exact-approach policy used by navigateToPosition. */
    public static RoutePreviewResult previewPositionRouteResult(ServerLevel level, SmartPlayerEntity npc,
                                                                   NpcProfile profile, BlockPos target) {
        return previewRouteResult(level, npc, profile, target, null, GoalMode.POSITION);
    }

    /** Preview the same entity-distance worksite policy used by navigateToEntity. */
    public static RoutePreviewResult previewEntityRouteResult(ServerLevel level, SmartPlayerEntity npc,
                                                                 NpcProfile profile, ItemEntity target) {
        if (target == null || !target.isAlive() || target.getItem().isEmpty()) {
            return new RoutePreviewResult(null, false);
        }
        return previewRouteResult(level, npc, profile, target.blockPosition(),
                target.position(), GoalMode.ENTITY);
    }

    private static RoutePreviewResult previewRouteResult(ServerLevel level, SmartPlayerEntity npc,
                                                           NpcProfile profile, BlockPos target,
                                                           GoalMode mode) {
        return previewRouteResult(level, npc, profile, target, null, mode);
    }

    private static RoutePreviewResult previewRouteResult(ServerLevel level, SmartPlayerEntity npc,
                                                           NpcProfile profile, BlockPos target,
                                                           Vec3 entityPosition, GoalMode mode) {
        if (level == null || npc == null || profile == null || target == null
                || !level.hasChunkAt(target)) {
            return new RoutePreviewResult(null, false);
        }
        if (!takePreviewBudget(level.getGameTime())) {
            return new RoutePreviewResult(null, true);
        }
        return new RoutePreviewResult(
                findRoute(level, npc, profile, target, entityPosition, mode), false);
    }

    /**
     * Compatibility convenience for callers that only need a route or null. This still
     * consumes the shared A* budget; use previewRouteResult when deferral matters.
     */
    public static RoutePreview previewRoute(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile, BlockPos target) {
        return previewRouteResult(level, npc, profile, target).preview();
    }

    /** Test-facing wrapper for the same safe placement operation used by route execution. */
    public static boolean placeSupportForTesting(ServerLevel level, SmartPlayerEntity npc,
                                                 NpcProfile profile, BlockPos position) {
        return placeSupportBlock(level, npc, profile, position);
    }
}
