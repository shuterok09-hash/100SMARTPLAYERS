package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Chooses a reachable combat position from local world geometry. NPCs value
 * cover, elevation and flanking differently according to their own risk profile,
 * weapon, health and the opponent's current defence.
 */
public final class NpcCombatEnvironmentTactics {
    private static final String POSITION_TARGET = "combat_environment_position";
    private static final String POSITION_KIND = "combat_environment_kind";
    private static final String POSITION_OPPONENT = "combat_environment_opponent";
    private static final String NEXT_POSITION_TICK = "combat_environment_next_tick";
    private static final long POSITION_INTERVAL_TICKS = 36L;
    private static final String PEEK_COVER = "combat_environment_peek_cover";
    private static final String PEEK_POSITION = "combat_environment_peek_position";
    private static final String PEEK_PHASE = "combat_environment_peek_phase";
    private static final String PEEK_OPPONENT = "combat_environment_peek_opponent";
    private static final String PEEK_UNTIL = "combat_environment_peek_until";
    private static final String PEEK_NEXT_TICK = "combat_environment_peek_next_tick";
    private static final long PEEK_EXPOSE_TICKS = 12L;
    private static final long PEEK_COOLDOWN_TICKS = 24L;

    private NpcCombatEnvironmentTactics() {
    }

    public enum Maneuver {
        COVER, HIGH_GROUND, CORNER_RETREAT, FLANK, PEEK
    }

    public record Candidate(Maneuver maneuver, int elevationAboveTarget,
                            double travelDistance, double targetDistance,
                            int pathNodes, boolean reachable) {
    }

    public record CombatPosition(BlockPos position, Maneuver maneuver, double score) {
    }

    /** Pure scoring function used by policy tests and the live position selector. */
    public static double scoreCandidate(NpcProfile profile, Candidate candidate,
                                        boolean hasBow, boolean targetRanged,
                                        boolean targetBlocking) {
        if (candidate == null || !candidate.reachable()
                || !Double.isFinite(candidate.travelDistance())
                || !Double.isFinite(candidate.targetDistance())) return -1_000.0D;

        int risk = profile == null ? 50 : NpcIndividualStrategy.traits(profile).riskTolerance();
        int exploration = profile == null ? 50
                : NpcIndividualStrategy.traits(profile).explorationDrive();
        int health = profile == null ? 20 : profile.health;
        double score = 18.0D - candidate.travelDistance() * 0.42D
                - Math.max(0, candidate.pathNodes()) * 0.12D
                - Math.max(0.0D, candidate.targetDistance() - (hasBow ? 10.0D : 6.0D)) * 1.1D;

        switch (candidate.maneuver()) {
            case COVER -> score += 8.0D + (100 - risk) * 0.08D
                    + (targetRanged ? 10.0D : 0.0D) + (health <= 15 ? 7.0D : 0.0D);
            case CORNER_RETREAT -> score += 7.0D + (100 - risk) * 0.08D
                    + (targetRanged ? 13.0D : 0.0D) + (health <= 15 ? 9.0D : 0.0D);
            case HIGH_GROUND -> score += hasBow
                    ? 15.0D + Math.min(5, Math.max(0, candidate.elevationAboveTarget() - 1)) * 1.6D
                    : -7.0D;
            case FLANK -> score += targetBlocking ? 25.0D
                    : (hasBow ? 8.0D : 10.0D) + exploration * 0.025D;
            case PEEK -> score += hasBow ? 17.0D + (100 - risk) * 0.04D : -12.0D;
        }

        if (targetRanged && candidate.maneuver() != Maneuver.COVER
                && candidate.maneuver() != Maneuver.CORNER_RETREAT
                && candidate.maneuver() != Maneuver.PEEK) score -= 7.0D;
        if (targetBlocking && candidate.maneuver() != Maneuver.FLANK) score -= 12.0D;
        if (candidate.targetDistance() < 2.8D) score -= 12.0D;
        return score;
    }

    /** Returns the best currently loaded and path-reachable tactical location. */
    public static CombatPosition previewCombatPosition(ServerLevel level, SmartPlayerEntity npc,
                                                        NpcProfile profile, LivingEntity target) {
        if (level == null || npc == null || profile == null || target == null) return null;
        boolean hasBow = NpcRangedCombat.hasUsableBow(level, profile);
        CombatPosition cover = selectCombatPosition(level, npc, profile, target);
        if (hasBow && isRangedThreat(target) && cover != null) {
            PeekPlan plan = findPeekPlan(level, npc, profile, target, cover);
            if (plan != null) return new CombatPosition(plan.peek(), Maneuver.PEEK, plan.score());
        }
        return cover;
    }

    /**
     * Maintains one tactical destination per NPC/opponent pair. Returns true while
     * moving to, or deliberately holding, the selected position.
     */
    public static boolean maintainPosition(ServerLevel level, SmartPlayerEntity npc,
                                           NpcProfile profile, LivingEntity target, long now) {
        if (level == null || npc == null || profile == null || target == null
                || !npc.isAlive() || !target.isAlive() || target.level() != level) return false;
        if (profile.structureSites == null) profile.structureSites = new java.util.HashMap<>();
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();

        boolean hasBow = NpcRangedCombat.hasUsableBow(level, profile);
        boolean targetRanged = isRangedThreat(target);
        boolean targetBlocking = target.isUsingItem() && target.getUseItem().is(Items.SHIELD);
        if (maintainPeekSequence(level, npc, profile, target, now, hasBow, targetRanged)) return true;
        if (!hasBow && !targetRanged && !targetBlocking
                && (profile.health > 15 || NpcIndividualStrategy.traits(profile).riskTolerance() >= 78)) {
            clear(profile);
            return false;
        }

        String targetId = target.getUUID().toString();
        BlockPos remembered = readPosition(profile);
        String rememberedOpponent = profile.structureSites.get(POSITION_OPPONENT);
        long nextTick = profile.taskCooldowns.getOrDefault(NEXT_POSITION_TICK, 0L);
        if (remembered != null && targetId.equals(rememberedOpponent)
                && level.hasChunkAt(remembered)) {
            if (now < nextTick) {
                Path active = npc.getNavigation().getPath();
                if (active != null && !npc.getNavigation().isDone()) return true;
                if (npc.distanceToSqr(remembered.getX() + 0.5D, remembered.getY(),
                        remembered.getZ() + 0.5D) <= 2.25D) return true;
                NpcPathfindingEngine.NavigationResult retry = NpcPathfindingEngine.navigateToPosition(
                        level, npc, profile, remembered, 1.0D);
                return retry == NpcPathfindingEngine.NavigationResult.MOVING
                        || retry == NpcPathfindingEngine.NavigationResult.ARRIVED;
            }
        } else {
            clear(profile);
        }
        if (now < nextTick) return false;

        CombatPosition choice = selectCombatPosition(level, npc, profile, target);
        if (choice == null || choice.score() < 17.0D
                || npc.distanceToSqr(choice.position().getX() + 0.5D,
                        choice.position().getY(), choice.position().getZ() + 0.5D) <= 3.0D) {
            profile.taskCooldowns.put(NEXT_POSITION_TICK, now + 12L);
            return false;
        }

        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                level, npc, profile, choice.position(), 1.0D);
        if (route != NpcPathfindingEngine.NavigationResult.MOVING
                && route != NpcPathfindingEngine.NavigationResult.ARRIVED) {
            profile.taskCooldowns.put(NEXT_POSITION_TICK, now + 12L);
            return false;
        }

        profile.structureSites.put(POSITION_TARGET, encode(choice.position()));
        profile.structureSites.put(POSITION_KIND, choice.maneuver().name());
        profile.structureSites.put(POSITION_OPPONENT, targetId);
        profile.taskCooldowns.put(NEXT_POSITION_TICK, now + POSITION_INTERVAL_TICKS);
        profile.lastAction = switch (choice.maneuver()) {
            case COVER -> "moving behind cover from " + target.getName().getString();
            case HIGH_GROUND -> "taking high ground against " + target.getName().getString();
            case CORNER_RETREAT -> "retreating around a corner from " + target.getName().getString();
            case FLANK -> "flanking around " + target.getName().getString();
            case PEEK -> "peeking from cover toward " + target.getName().getString();
        };
        return true;
    }

    /** True while this opponent-specific environmental maneuver owns the live route. */
    public static boolean isNavigatingToCombatPosition(SmartPlayerEntity npc,
                                                        NpcProfile profile,
                                                        LivingEntity target) {
        if (npc == null || profile == null || target == null || profile.structureSites == null) return false;
        String opponent = profile.structureSites.get(POSITION_OPPONENT);
        if (!target.getUUID().toString().equals(opponent)) return false;
        BlockPos position = readPosition(profile);
        return isEnRoute(npc, position);
    }

    private static boolean isEnRoute(SmartPlayerEntity npc, BlockPos position) {
        return position != null && position.equals(npc.getPathfindingGoal())
                && npc.distanceToSqr(position.getX() + 0.5D, position.getY(),
                        position.getZ() + 0.5D) > 2.25D;
    }

    public static void clear(NpcProfile profile) {
        if (profile == null) return;
        if (profile.structureSites != null) {
            profile.structureSites.remove(POSITION_TARGET);
            profile.structureSites.remove(POSITION_KIND);
            profile.structureSites.remove(POSITION_OPPONENT);
        }
        clearPeekState(profile, true);
        if (profile.taskCooldowns != null) profile.taskCooldowns.remove(NEXT_POSITION_TICK);
    }

    private record PeekPlan(BlockPos cover, BlockPos peek, double score) {
    }

    /**
     * Executes a short cover/expose/retreat cycle for bow users facing a ranged
     * opponent. The exposed phase is deliberately brief; it gives the normal
     * ranged-attack reflex a real line of sight before the NPC ducks back.
     */
    private static boolean maintainPeekSequence(ServerLevel level, SmartPlayerEntity npc,
                                                NpcProfile profile, LivingEntity target, long now,
                                                boolean hasBow, boolean targetRanged) {
        if (!hasBow || !targetRanged) {
            clearPeekState(profile, true);
            return false;
        }
        String targetId = target.getUUID().toString();
        String opponent = profile.structureSites.get(PEEK_OPPONENT);
        String phase = profile.structureSites.getOrDefault(PEEK_PHASE, "");
        BlockPos cover = readPosition(profile, PEEK_COVER);
        BlockPos peek = readPosition(profile, PEEK_POSITION);

        if (!targetId.equals(opponent) || cover == null || peek == null
                || !level.hasChunkAt(cover) || !level.hasChunkAt(peek)) {
            clearPeekState(profile, false);
            long next = profile.taskCooldowns.getOrDefault(PEEK_NEXT_TICK, 0L);
            if (next > now) return false;
            CombatPosition coverChoice = selectCombatPosition(level, npc, profile, target);
            if (coverChoice == null || (coverChoice.maneuver() != Maneuver.COVER
                    && coverChoice.maneuver() != Maneuver.CORNER_RETREAT)) return false;
            PeekPlan plan = findPeekPlan(level, npc, profile, target, coverChoice);
            if (plan == null) return false;
            cover = plan.cover();
            peek = plan.peek();
            profile.structureSites.put(PEEK_COVER, encode(cover));
            profile.structureSites.put(PEEK_POSITION, encode(peek));
            profile.structureSites.put(PEEK_OPPONENT, targetId);
            phase = "cover";
            profile.structureSites.put(PEEK_PHASE, phase);
            profile.lastAction = "taking cover before peeking at " + target.getName().getString();
        }

        if ("cooldown".equals(phase)) {
            long next = profile.taskCooldowns.getOrDefault(PEEK_NEXT_TICK, 0L);
            if (now < next) return true;
            clearPeekState(profile, false);
            profile.structureSites.remove(POSITION_TARGET);
            profile.structureSites.remove(POSITION_KIND);
            profile.structureSites.remove(POSITION_OPPONENT);
            profile.taskCooldowns.remove(NEXT_POSITION_TICK);
            return false;
        }

        if ("cover".equals(phase)) {
            if (isAtPosition(npc, cover)) {
                phase = "expose";
                profile.structureSites.put(PEEK_PHASE, phase);
                profile.taskCooldowns.remove(PEEK_UNTIL);
                profile.lastAction = "peeking out from cover at " + target.getName().getString();
            }
            return routePeekTo(level, npc, profile, target, phase.equals("cover") ? cover : peek, now);
        }

        if ("expose".equals(phase)) {
            if (!isAtPosition(npc, peek)) {
                profile.lastAction = "moving into a brief firing peek";
                return routePeekTo(level, npc, profile, target, peek, now);
            }
            long until = profile.taskCooldowns.getOrDefault(PEEK_UNTIL, 0L);
            if (until <= 0L) {
                profile.taskCooldowns.put(PEEK_UNTIL, now + PEEK_EXPOSE_TICKS);
                profile.lastAction = "holding a brief firing peek from cover";
                npc.getNavigation().stop();
                return true;
            }
            if (now < until) {
                npc.getNavigation().stop();
                return true;
            }
            phase = "retreat";
            profile.structureSites.put(PEEK_PHASE, phase);
            profile.lastAction = "ducking back behind cover after the firing peek";
        }

        if ("retreat".equals(phase)) {
            if (isAtPosition(npc, cover)) {
                profile.structureSites.put(PEEK_PHASE, "cooldown");
                profile.taskCooldowns.put(PEEK_NEXT_TICK, now + PEEK_COOLDOWN_TICKS);
                profile.taskCooldowns.remove(PEEK_UNTIL);
                profile.lastAction = "resetting behind cover before the next peek";
                npc.getNavigation().stop();
                return true;
            }
            return routePeekTo(level, npc, profile, target, cover, now);
        }
        return false;
    }

    private static boolean routePeekTo(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
                                       LivingEntity target, BlockPos destination, long now) {
        profile.structureSites.put(POSITION_TARGET, encode(destination));
        profile.structureSites.put(POSITION_KIND, Maneuver.PEEK.name());
        profile.structureSites.put(POSITION_OPPONENT, target.getUUID().toString());
        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                level, npc, profile, destination, 1.0D);
        if (route == NpcPathfindingEngine.NavigationResult.MOVING
                || route == NpcPathfindingEngine.NavigationResult.ARRIVED) return true;
        clearPeekState(profile, false);
        profile.structureSites.remove(POSITION_TARGET);
        profile.structureSites.remove(POSITION_KIND);
        profile.structureSites.remove(POSITION_OPPONENT);
        profile.taskCooldowns.remove(NEXT_POSITION_TICK);
        profile.taskCooldowns.put(PEEK_NEXT_TICK, now + 20L);
        return false;
    }

    private static boolean isAtPosition(SmartPlayerEntity npc, BlockPos position) {
        // A 0.9-block radius accepts the center of the destination block but not
        // an adjacent peek tile. The wider navigation arrival radius is inappropriate
        // here because the retreat target can be exactly one block away.
        return position != null && npc.distanceToSqr(position.getX() + 0.5D,
                position.getY(), position.getZ() + 0.5D) <= 0.81D;
    }

    private static PeekPlan findPeekPlan(ServerLevel level, SmartPlayerEntity npc,
                                         NpcProfile profile, LivingEntity target,
                                         CombatPosition coverChoice) {
        if (coverChoice == null || coverChoice.position() == null) return null;
        BlockPos cover = coverChoice.position();
        Vec3 coverEye = new Vec3(cover.getX() + 0.5D, cover.getY() + 1.62D, cover.getZ() + 0.5D);
        if (hasLineOfSight(level, npc, coverEye, target.getEyePosition())) return null;

        PeekPlan best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int steps = Math.abs(dx) + Math.abs(dz);
                if (steps < 1 || steps > 3) continue;
                BlockPos peek = cover.offset(dx, 0, dz);
                if (!isSafeStand(level, peek) || !level.getWorldBorder().isWithinBounds(peek)) continue;
                double targetDistance = Math.sqrt(peek.distToCenterSqr(
                        target.getX(), target.getY(), target.getZ()));
                if (targetDistance < 3.0D || targetDistance > 13.0D) continue;
                Vec3 peekEye = new Vec3(peek.getX() + 0.5D, peek.getY() + 1.62D, peek.getZ() + 0.5D);
                if (!hasLineOfSight(level, npc, peekEye, target.getEyePosition())) continue;
                Path path = npc.getNavigation().createPath(peek, 0);
                if (path == null || !path.canReach()) continue;
                double travel = Math.sqrt(npc.distanceToSqr(
                        peek.getX() + 0.5D, peek.getY(), peek.getZ() + 0.5D));
                Candidate candidate = new Candidate(Maneuver.PEEK,
                        peek.getY() - target.blockPosition().getY(), travel,
                        targetDistance, path.getNodeCount(), true);
                double score = scoreCandidate(profile, candidate, true, true, false)
                        - steps * 1.8D;
                if (score > bestScore) {
                    best = new PeekPlan(cover.immutable(), peek.immutable(), score);
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static void clearPeekState(NpcProfile profile, boolean clearCooldown) {
        if (profile == null) return;
        if (profile.structureSites != null) {
            profile.structureSites.remove(PEEK_COVER);
            profile.structureSites.remove(PEEK_POSITION);
            profile.structureSites.remove(PEEK_PHASE);
            profile.structureSites.remove(PEEK_OPPONENT);
        }
        if (profile.taskCooldowns != null) {
            profile.taskCooldowns.remove(PEEK_UNTIL);
            if (clearCooldown) profile.taskCooldowns.remove(PEEK_NEXT_TICK);
        }
    }

    private static BlockPos readPosition(NpcProfile profile, String key) {
        if (profile == null || profile.structureSites == null) return null;
        String value = profile.structureSites.get(key);
        if (value == null || value.isBlank()) return null;
        try {
            String[] parts = value.split("\\|", -1);
            if (parts.length != 3) return null;
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static CombatPosition selectCombatPosition(ServerLevel level, SmartPlayerEntity npc,
                                                        NpcProfile profile, LivingEntity target) {
        boolean hasBow = NpcRangedCombat.hasUsableBow(level, profile);
        boolean targetRanged = isRangedThreat(target);
        boolean targetBlocking = target.isUsingItem() && target.getUseItem().is(Items.SHIELD);
        Vec3 currentAway = npc.position().subtract(target.position());
        double currentLength = Math.sqrt(currentAway.x * currentAway.x + currentAway.z * currentAway.z);
        if (currentLength < 0.001D) return null;
        Vec3 currentDirection = new Vec3(currentAway.x / currentLength, 0.0D,
                currentAway.z / currentLength);
        double currentRange = Math.sqrt(npc.distanceToSqr(target));

        int[][] directions = {
                {1, 0}, {-1, 0}, {0, 1}, {0, -1},
                {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
        };
        CombatPosition best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        // A bounded ring scan keeps combat decisions local and never forces chunks.
        for (int radius : new int[]{4, 6}) {
            for (int[] direction : directions) {
                double scale = direction[0] != 0 && direction[1] != 0 ? 0.70710678D : 1.0D;
                int x = target.blockPosition().getX() + (int) Math.round(direction[0] * radius * scale);
                int z = target.blockPosition().getZ() + (int) Math.round(direction[1] * radius * scale);
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                BlockPos column = new BlockPos(x, target.blockPosition().getY(), z);
                if (!level.hasChunkAt(column)) continue;

                for (int dy = -1; dy <= 4; dy++) {
                    BlockPos feet = column.offset(0, dy, 0);
                    if (!isSafeStand(level, feet) || !level.getWorldBorder().isWithinBounds(feet)) continue;
                    double targetDistance = Math.sqrt(feet.distToCenterSqr(
                            target.getX(), target.getY(), target.getZ()));
                    if (targetDistance < 3.0D || targetDistance > (hasBow ? 13.0D : 8.0D)) continue;

                    double travel = Math.sqrt(npc.distanceToSqr(
                            feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D));
                    if (travel < 1.8D || travel > 13.0D) continue;

                    Path path = npc.getNavigation().createPath(feet, 0);
                    if (path == null || !path.canReach()) continue;

                    Vec3 eye = new Vec3(feet.getX() + 0.5D, feet.getY() + 1.62D,
                            feet.getZ() + 0.5D);
                    boolean visible = hasLineOfSight(level, npc, eye, target.getEyePosition());
                    boolean covered = !visible;
                    Vec3 candidateAway = new Vec3(eye.x - target.getX(), 0.0D,
                            eye.z - target.getZ());
                    double candidateLength = Math.sqrt(candidateAway.lengthSqr());
                    if (candidateLength < 0.001D) continue;
                    double dot = currentDirection.dot(candidateAway.scale(1.0D / candidateLength));
                    boolean flankAngle = dot < 0.60D;
                    int elevation = feet.getY() - target.blockPosition().getY();

                    Maneuver maneuver;
                    if (targetBlocking && flankAngle && visible) {
                        maneuver = Maneuver.FLANK;
                    } else if (covered && (targetRanged || profile.health <= 15)
                            && targetDistance > currentRange + 0.5D) {
                        maneuver = Maneuver.CORNER_RETREAT;
                    } else if (covered) {
                        maneuver = Maneuver.COVER;
                    } else if (hasBow && elevation >= 2) {
                        maneuver = Maneuver.HIGH_GROUND;
                    } else if (targetBlocking && flankAngle) {
                        maneuver = Maneuver.FLANK;
                    } else {
                        continue;
                    }

                    Candidate candidate = new Candidate(maneuver, elevation, travel,
                            targetDistance, path.getNodeCount(), true);
                    double score = scoreCandidate(profile, candidate, hasBow,
                            targetRanged, targetBlocking);
                    if (score > bestScore) {
                        best = new CombatPosition(feet.immutable(), maneuver, score);
                        bestScore = score;
                    }
                }
            }
        }
        return best;
    }

    private static boolean isRangedThreat(LivingEntity target) {
        return target.getMainHandItem().is(Items.BOW)
                || target.getMainHandItem().is(Items.CROSSBOW)
                || target.getMainHandItem().is(Items.TRIDENT);
    }

    private static boolean hasLineOfSight(ServerLevel level, SmartPlayerEntity npc,
                                          Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, npc)).getType() == HitResult.Type.MISS;
    }

    private static boolean isSafeStand(ServerLevel level, BlockPos feet) {
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())
                || !level.hasChunkAt(feet.below())
                || !level.getFluidState(feet).isEmpty()
                || !level.getFluidState(feet.above()).isEmpty()
                || !level.getFluidState(feet.below()).isEmpty()
                || !level.getBlockState(feet).isAir()
                || !level.getBlockState(feet.above()).isAir()) return false;
        BlockPos floor = feet.below();
        var state = level.getBlockState(floor);
        return state.isFaceSturdy(level, floor, Direction.UP)
                && !state.is(Blocks.MAGMA_BLOCK) && !state.is(Blocks.CAMPFIRE)
                && !state.is(Blocks.SOUL_CAMPFIRE) && !state.is(Blocks.CACTUS);
    }

    private static BlockPos readPosition(NpcProfile profile) {
        return readPosition(profile, POSITION_TARGET);
    }

    private static String encode(BlockPos position) {
        return position.getX() + "|" + position.getY() + "|" + position.getZ();
    }
}
