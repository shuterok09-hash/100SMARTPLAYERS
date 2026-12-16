package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * Individual ranged-combat positioning.
 *
 * Every archer chooses a stable personal flank and preferred distance from its own
 * identity and risk tolerance. Position candidates are limited to loaded, safe,
 * reachable ground; the tactic never teleports an entity or loads a chunk.
 */
public final class NpcCombatTactics {
    private static final String NEXT_REPOSITION_TICK = "combat_ranged_reposition_next_tick";
    private static final String FLANK_SIGN = "combat_ranged_flank_sign";
    private static final String REPOSITION_TARGET = "combat_ranged_reposition_target";
    private static final long REPOSITION_INTERVAL_TICKS = 40L;
    private static final String RETREAT_NEXT_TICK = "combat_emergency_retreat_next_tick";
    private static final String RETREAT_TARGET = "combat_emergency_retreat_target";
    private static final long RETREAT_INTERVAL_TICKS = 30L;
    private static final int CANDIDATE_VERTICAL_RADIUS = 4;
    private static final double MIN_TACTICAL_RANGE_SQUARED = 25.0D;
    private static final double MAX_TACTICAL_RANGE_SQUARED = 1_600.0D;

    private NpcCombatTactics() {
    }

    /** Bold NPCs stand closer; cautious or wounded NPCs keep more distance. */
    public static double preferredRangedDistance(NpcProfile profile) {
        NpcIndividualStrategy.Traits traits = NpcIndividualStrategy.traits(profile);
        double preferred = 7.0D + (100 - traits.riskTolerance()) * 0.06D;
        if (profile != null && profile.health <= 12) preferred += 2.5D;
        if (profile != null && profile.hunger <= 25) preferred += 1.0D;
        return Math.max(7.0D, Math.min(16.0D, preferred));
    }

    /** Stable initial flank side; never shared by a whole clan or party. */
    public static int initialFlankSign(NpcProfile profile) {
        return NpcIndividualStrategy.traits(profile).explorationDrive() >= 50 ? 1 : -1;
    }

    /**
     * Repositions an archer around a visible hostile target, rotating sides over time.
     * Returns true while a valid flank goal is being followed or held.
     */
    public static boolean maintainRangedSpacing(ServerLevel level, SmartPlayerEntity npc,
                                                NpcProfile profile, LivingEntity target, long now) {
        if (level == null || npc == null || profile == null || !(target instanceof Enemy)
                || !npc.isAlive() || !target.isAlive() || target.level() != level
                || !NpcRangedCombat.hasUsableBow(level, profile)
                || !npc.hasLineOfSight(target)) return false;

        double targetDistance = npc.distanceToSqr(target);
        if (targetDistance < MIN_TACTICAL_RANGE_SQUARED
                || targetDistance > MAX_TACTICAL_RANGE_SQUARED) return false;

        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        if (profile.structureSites == null) profile.structureSites = new java.util.HashMap<>();

        BlockPos remembered = readRememberedTarget(profile);
        long nextReposition = profile.taskCooldowns.getOrDefault(NEXT_REPOSITION_TICK, 0L);
        if (remembered != null && remembered.equals(npc.getPathfindingGoal()) && now < nextReposition) {
            Path active = npc.getNavigation().getPath();
            if ((active != null && !npc.getNavigation().isDone())
                    || npc.distanceToSqr(remembered.getX() + 0.5D, remembered.getY(),
                            remembered.getZ() + 0.5D) <= 2.25D) {
                return true;
            }
            // Preserve the chosen side during the cooldown, but retry the same route
            // if vanilla navigation ended early or its first move was deferred.
            NpcPathfindingEngine.NavigationResult retry = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, remembered, 0.95D);
            return retry == NpcPathfindingEngine.NavigationResult.MOVING
                    || retry == NpcPathfindingEngine.NavigationResult.ARRIVED;
        }
        if (now < nextReposition) return false;

        BlockPos destination = selectRangedPosition(level, npc, profile, target);
        if (destination == null) return false;

        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                level, npc, profile, destination, 0.95D);
        if (route != NpcPathfindingEngine.NavigationResult.MOVING
                && route != NpcPathfindingEngine.NavigationResult.ARRIVED) {
            profile.lastAction = "ranged flank route deferred or blocked (" + route + ") to "
                    + destination + "; " + profile.lastAction;
            return false;
        }

        profile.structureSites.put(REPOSITION_TARGET, encode(destination));
        profile.taskCooldowns.put(NEXT_REPOSITION_TICK, now + REPOSITION_INTERVAL_TICKS);
        int nextSide = -profile.taskCooldowns.getOrDefault(
                FLANK_SIGN, (long) initialFlankSign(profile)).intValue();
        profile.taskCooldowns.put(FLANK_SIGN, (long) nextSide);
        profile.lastAction = "flanking to keep bow distance from " + target.getName().getString();
        return true;
    }


    /**
     * Personal health threshold for disengaging from a fight. Cautious NPCs withdraw
     * earlier; hunger and an empty food reserve make every individual more conservative.
     */
    public static int retreatHealthThreshold(NpcProfile profile) {
        if (profile == null) return 7;
        int caution = (100 - NpcIndividualStrategy.traits(profile).riskTolerance()) / 20;
        int threshold = 5 + caution;
        if (profile.hunger <= 25) threshold += 2;
        if (profile.hunger <= 45 && profile.totalFood() == 0) threshold += 1;
        return Math.max(5, Math.min(12, threshold));
    }

    /** True when this NPC's own condition justifies an emergency disengagement. */
    public static boolean shouldRetreat(NpcProfile profile) {
        return profile != null && profile.alive && profile.health > 0
                && profile.health <= retreatHealthThreshold(profile);
    }

    /**
     * Moves a critically wounded NPC to a reachable, loaded position farther from its
     * current opponent. The target and retry timer are per-NPC persistent state; no
     * group command, teleport, or chunk loading is involved.
     */
    public static boolean maintainEmergencyRetreat(ServerLevel level, SmartPlayerEntity npc,
                                                     NpcProfile profile, LivingEntity threat,
                                                     long now) {
        if (level == null || npc == null || profile == null || !npc.isAlive()
                || threat == null || !threat.isAlive() || threat.level() != level) return false;
        if (!shouldRetreat(profile)) {
            clearEmergencyRetreat(profile);
            return false;
        }

        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        if (profile.structureSites == null) profile.structureSites = new java.util.HashMap<>();
        BlockPos remembered = readRetreatTarget(profile);
        long nextReposition = profile.taskCooldowns.getOrDefault(RETREAT_NEXT_TICK, 0L);
        if (remembered != null && remembered.equals(npc.getPathfindingGoal())
                && now < nextReposition) {
            Path active = npc.getNavigation().getPath();
            if ((active != null && !npc.getNavigation().isDone())
                    || npc.distanceToSqr(remembered.getX() + 0.5D, remembered.getY(),
                            remembered.getZ() + 0.5D) <= 2.25D) {
                return true;
            }
            NpcPathfindingEngine.NavigationResult retry = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, remembered, 1.05D);
            return retry == NpcPathfindingEngine.NavigationResult.MOVING
                    || retry == NpcPathfindingEngine.NavigationResult.ARRIVED;
        }
        if (now < nextReposition) return false;

        BlockPos destination = selectEmergencyRetreatPosition(level, npc, threat);
        if (destination == null) return false;
        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                level, npc, profile, destination, 1.05D);
        if (route != NpcPathfindingEngine.NavigationResult.MOVING
                && route != NpcPathfindingEngine.NavigationResult.ARRIVED) return false;

        profile.structureSites.put(RETREAT_TARGET, encode(destination));
        profile.taskCooldowns.put(RETREAT_NEXT_TICK, now + RETREAT_INTERVAL_TICKS);
        profile.lastAction = "retreating to recover from " + threat.getName().getString();
        return true;
    }

    /** Clears retreat state after recovery or when combat ends. */
    public static void clearEmergencyRetreat(NpcProfile profile) {
        if (profile == null) return;
        if (profile.structureSites != null) profile.structureSites.remove(RETREAT_TARGET);
        if (profile.taskCooldowns != null) profile.taskCooldowns.remove(RETREAT_NEXT_TICK);
    }

    /** Exposed for deterministic GameTests. */
    public static BlockPos previewEmergencyRetreatPosition(ServerLevel level,
                                                             SmartPlayerEntity npc,
                                                             LivingEntity threat) {
        if (level == null || npc == null || threat == null) return null;
        return selectEmergencyRetreatPosition(level, npc, threat);
    }

    private static BlockPos selectEmergencyRetreatPosition(ServerLevel level,
                                                            SmartPlayerEntity npc,
                                                            LivingEntity threat) {
        Vec3 away = npc.position().subtract(threat.position());
        double horizontalLength = Math.sqrt(away.x * away.x + away.z * away.z);
        if (horizontalLength < 0.001D) return null;

        double baseAngle = Math.atan2(away.z, away.x);
        double currentRange = Math.sqrt(npc.distanceToSqr(threat));
        double[] angleOffsets = {0.0D, -0.62D, 0.62D, -1.15D, 1.15D};
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;

        // Only inspect a small fan in already-loaded terrain. This runs on emergency
        // decisions, not every ordinary combat tick.
        for (double radius : new double[]{9.0D, 13.0D}) {
            for (double offset : angleOffsets) {
                double angle = baseAngle + offset;
                int x = (int) Math.round(npc.getX() + Math.cos(angle) * radius);
                int z = (int) Math.round(npc.getZ() + Math.sin(angle) * radius);
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;

                BlockPos probe = new BlockPos(x, npc.blockPosition().getY(), z);
                if (!level.hasChunkAt(probe)) continue;
                for (int dy = -1; dy <= 2; dy++) {
                    BlockPos feet = probe.offset(0, dy, 0);
                    if (!isSafeRangedStand(level, feet)
                            || !level.getWorldBorder().isWithinBounds(feet)) continue;

                    Path path = npc.getNavigation().createPath(feet, 0);
                    if (path == null || !path.canReach()) continue;
                    double futureRange = Math.sqrt(feet.distToCenterSqr(
                            threat.getX(), threat.getY(), threat.getZ()));
                    if (futureRange < currentRange + 2.0D) continue;

                    double travel = npc.distanceToSqr(
                            feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);
                    double progress = futureRange - currentRange;
                    double score = travel - progress * 5.0D
                            + Math.abs(dy) * 12.0D + path.getNodeCount() * 0.5D;
                    if (score < bestScore) {
                        best = feet.immutable();
                        bestScore = score;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos readRetreatTarget(NpcProfile profile) {
        if (profile.structureSites == null) return null;
        String value = profile.structureSites.get(RETREAT_TARGET);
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

    /** Clears only the tactical marker; the next task owns the next navigation goal. */
    public static void clearRangedPosition(NpcProfile profile) {
        if (profile == null) return;
        if (profile.structureSites != null) profile.structureSites.remove(REPOSITION_TARGET);
        if (profile.taskCooldowns != null) {
            profile.taskCooldowns.remove(NEXT_REPOSITION_TICK);
            profile.taskCooldowns.remove(FLANK_SIGN);
        }
    }

    /** Exposed read-only for deterministic GameTests. */
    public static BlockPos previewRangedPosition(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile, LivingEntity target) {
        if (level == null || npc == null || profile == null || target == null) return null;
        return selectRangedPosition(level, npc, profile, target);
    }

    private static BlockPos selectRangedPosition(ServerLevel level, SmartPlayerEntity npc,
                                                 NpcProfile profile, LivingEntity target) {
        Vec3 away = npc.position().subtract(target.position());
        double horizontalLength = Math.sqrt(away.x * away.x + away.z * away.z);
        if (horizontalLength < 0.001D) return null;

        double baseAngle = Math.atan2(away.z, away.x);
        double desiredRange = preferredRangedDistance(profile);
        int sign = profile.taskCooldowns == null
                ? initialFlankSign(profile)
                : profile.taskCooldowns.getOrDefault(
                        FLANK_SIGN, (long) initialFlankSign(profile)).intValue();
        double[] angleOffsets = {
                sign * 0.85D, -sign * 0.85D,
                sign * 1.25D, -sign * 1.25D
        };

        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        for (int attempt = 0; attempt < angleOffsets.length; attempt++) {
            double angle = baseAngle + angleOffsets[attempt];
            int x = (int) Math.round(target.getX() + Math.cos(angle) * desiredRange);
            int z = (int) Math.round(target.getZ() + Math.sin(angle) * desiredRange);
            if (!NpcDimensionPolicy.withinTravelBounds(
                    level.dimension().identifier().toString(), x, z)) continue;

            BlockPos probe = new BlockPos(x, npc.blockPosition().getY(), z);
            if (!level.hasChunkAt(probe)) continue;
            for (int dy = -CANDIDATE_VERTICAL_RADIUS; dy <= CANDIDATE_VERTICAL_RADIUS; dy++) {
                BlockPos feet = probe.offset(0, dy, 0);
                if (!isSafeRangedStand(level, feet)
                        || !level.getWorldBorder().isWithinBounds(feet)) continue;

                // Vanilla direct paths are a useful preference, not a hard gate:
                // the local A* navigator may still find a valid first step around terrain.
                Path path = npc.getNavigation().createPath(feet, 0);
                double pathPenalty = path == null || !path.canReach() ? 24.0D : 0.0D;

                double range = Math.sqrt(feet.distToCenterSqr(
                        target.getX(), target.getY(), target.getZ()));
                double travel = npc.distanceToSqr(
                        feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);
                double sidePenalty = attempt % 2 == 0 ? 0.0D : 1.5D;
                double score = travel + Math.abs(range - desiredRange) * 8.0D
                        + Math.abs(dy) * 10.0D + sidePenalty + pathPenalty;
                if (score < bestScore) {
                    best = feet.immutable();
                    bestScore = score;
                }
            }
        }
        return best;
    }

    private static boolean isSafeRangedStand(ServerLevel level, BlockPos feet) {
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(feet.above())
                || !level.hasChunkAt(feet.below())
                || !level.getFluidState(feet).isEmpty()
                || !level.getFluidState(feet.above()).isEmpty()
                || !level.getFluidState(feet.below()).isEmpty()
                || !level.getBlockState(feet).isAir()
                || !level.getBlockState(feet.above()).isAir()) return false;
        BlockPos floor = feet.below();
        var floorState = level.getBlockState(floor);
        return floorState.isFaceSturdy(level, floor, Direction.UP)
                && !floorState.is(Blocks.MAGMA_BLOCK)
                && !floorState.is(Blocks.CAMPFIRE)
                && !floorState.is(Blocks.SOUL_CAMPFIRE)
                && !floorState.is(Blocks.CACTUS);
    }

    private static String encode(BlockPos position) {
        return position.getX() + "|" + position.getY() + "|" + position.getZ();
    }

    private static BlockPos readRememberedTarget(NpcProfile profile) {
        if (profile.structureSites == null) return null;
        String value = profile.structureSites.get(REPOSITION_TARGET);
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
}
