package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.sim.NpcClanEngine;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.Projectile;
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
    private static final String PROJECTILE_DODGE_NEXT_TICK = "combat_projectile_dodge_next_tick";
    private static final String PROJECTILE_DODGE_TARGET = "combat_projectile_dodge_target";
    private static final long PROJECTILE_DODGE_HOLD_TICKS = 18L;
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

    /**
     * True while a live combat maneuver has an outstanding navigation destination.
     * MeleeAttackGoal must not overwrite these routes with its ordinary chase path.
     */
    public static boolean isNavigatingToCombatPosition(SmartPlayerEntity npc,
                                                        NpcProfile profile,
                                                        LivingEntity target,
                                                        long now) {
        if (npc == null || profile == null) return false;
        if (isProjectileEvasionActive(profile, now)) return true;
        BlockPos retreat = readRetreatTarget(profile);
        if (isEnRoute(npc, retreat)) return true;
        BlockPos ranged = readRememberedTarget(profile);
        if (target instanceof Enemy && isEnRoute(npc, ranged)) return true;
        return false;
    }

    private static boolean isEnRoute(SmartPlayerEntity npc, BlockPos destination) {
        return destination != null && destination.equals(npc.getPathfindingGoal())
                && npc.distanceToSqr(destination.getX() + 0.5D, destination.getY(),
                        destination.getZ() + 0.5D) > 2.25D;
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

    /**
     * Uses SmartBrainLib's swept-projectile sensor to choose an immediate evasive route.
     * Only projectiles launched by hostile mobs or hostile player/NPC factions are treated
     * as threats. Candidate cells must be safe, loaded, inside the travel border and reachable.
     */
    public static boolean maintainProjectileEvasion(ServerLevel level, SmartPlayerEntity npc,
                                                     NpcProfile profile,
                                                     java.util.List<? extends Projectile> incoming,
                                                     long now) {
        if (level == null || npc == null || profile == null || !npc.isAlive()) return false;
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        if (profile.structureSites == null) profile.structureSites = new java.util.HashMap<>();

        BlockPos remembered = readProjectileDodgeTarget(profile);
        long expiresAt = profile.taskCooldowns.getOrDefault(PROJECTILE_DODGE_NEXT_TICK, 0L);
        if (remembered != null && now < expiresAt) {
            if (npc.distanceToSqr(remembered.getX() + 0.5D, remembered.getY(),
                    remembered.getZ() + 0.5D) <= 2.25D) {
                clearProjectileEvasion(profile);
                return false;
            }
            if (remembered.equals(npc.getPathfindingGoal())) {
                Path active = npc.getNavigation().getPath();
                if (active != null && !npc.getNavigation().isDone()) return true;
            }
            NpcPathfindingEngine.NavigationResult retry = NpcPathfindingEngine.navigateToPosition(
                    level, npc, profile, remembered, 1.15D);
            if (retry == NpcPathfindingEngine.NavigationResult.MOVING
                    || retry == NpcPathfindingEngine.NavigationResult.ARRIVED) return true;
            clearProjectileEvasion(profile);
        } else if (remembered != null) {
            clearProjectileEvasion(profile);
        }

        if (incoming == null || incoming.isEmpty()) return false;
        ProjectileThreat threat = findProjectileThreat(level, npc, profile, incoming);
        if (threat == null) return false;
        BlockPos destination = selectProjectileDodgePosition(level, npc, threat);
        if (destination == null) return false;

        NpcPathfindingEngine.NavigationResult route = NpcPathfindingEngine.navigateToPosition(
                level, npc, profile, destination, 1.15D);
        if (route != NpcPathfindingEngine.NavigationResult.MOVING
                && route != NpcPathfindingEngine.NavigationResult.ARRIVED) return false;

        profile.structureSites.put(PROJECTILE_DODGE_TARGET, encode(destination));
        profile.taskCooldowns.put(PROJECTILE_DODGE_NEXT_TICK, now + PROJECTILE_DODGE_HOLD_TICKS);
        profile.lastAction = "dodging incoming projectile from "
                + (threat.projectile().getOwner() == null ? "unknown source"
                        : threat.projectile().getOwner().getName().getString());
        return true;
    }

    /** Called by the slower strategic planner after the per-tick SBL reflex has run. */
    public static boolean isProjectileEvasionActive(NpcProfile profile, long now) {
        return profile != null && profile.structureSites != null
                && profile.structureSites.containsKey(PROJECTILE_DODGE_TARGET)
                && profile.taskCooldowns != null
                && now < profile.taskCooldowns.getOrDefault(PROJECTILE_DODGE_NEXT_TICK, 0L);
    }

    private static void clearProjectileEvasion(NpcProfile profile) {
        if (profile == null) return;
        if (profile.structureSites != null) profile.structureSites.remove(PROJECTILE_DODGE_TARGET);
        if (profile.taskCooldowns != null) profile.taskCooldowns.remove(PROJECTILE_DODGE_NEXT_TICK);
    }

    private record ProjectileThreat(Projectile projectile, double impactTicks) {
    }

    private static ProjectileThreat findProjectileThreat(ServerLevel level, SmartPlayerEntity npc,
                                                           NpcProfile profile,
                                                           java.util.List<? extends Projectile> incoming) {
        ProjectileThreat best = null;
        double bestImpact = Double.MAX_VALUE;
        for (Projectile projectile : incoming) {
            if (projectile == null || !projectile.isAlive()
                    || !isHostileProjectile(level, npc, profile, projectile)) continue;
            Vec3 velocity = projectile.getDeltaMovement();
            double speedSquared = velocity.lengthSqr();
            if (speedSquared < 0.04D) continue;
            Vec3 toNpc = npc.getBoundingBox().getCenter().subtract(projectile.position());
            double impactTicks = toNpc.dot(velocity) / speedSquared;
            if (!Double.isFinite(impactTicks) || impactTicks < 0.0D || impactTicks > 12.0D) continue;
            Vec3 closest = projectile.position().add(velocity.scale(impactTicks));
            double missDistance = closest.distanceTo(npc.getBoundingBox().getCenter());
            if (missDistance > 1.65D || impactTicks >= bestImpact) continue;
            best = new ProjectileThreat(projectile, impactTicks);
            bestImpact = impactTicks;
        }
        return best;
    }

    private static boolean isHostileProjectile(ServerLevel level, SmartPlayerEntity npc,
                                                NpcProfile profile, Projectile projectile) {
        Entity owner = projectile.getOwner();
        if (owner == null || owner == npc || !owner.isAlive()) return false;
        if (owner instanceof Enemy) return true;
        if (!(owner instanceof SmartPlayerEntity) && !(owner instanceof ServerPlayer)) return false;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        if (owner instanceof SmartPlayerEntity other) {
            NpcProfile otherProfile = data.profile(other.getUUID().toString());
            return otherProfile != null && NpcClanEngine.isHostileToNpc(data, profile, otherProfile);
        }
        return owner instanceof ServerPlayer player
                && NpcClanEngine.isHostileToPlayer(data, profile, player.getUUID());
    }

    private static BlockPos selectProjectileDodgePosition(ServerLevel level, SmartPlayerEntity npc,
                                                            ProjectileThreat threat) {
        Projectile projectile = threat.projectile();
        Vec3 velocity = projectile.getDeltaMovement();
        Vec3 lineStart = projectile.position();
        double lookAhead = Math.min(12.0D, Math.max(3.0D, threat.impactTicks() + 2.5D));
        Vec3 lineEnd = lineStart.add(velocity.scale(lookAhead));
        BlockPos origin = npc.blockPosition();
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;

        // Sample a compact ring; we do not scan or force-load chunks for a panic reaction.
        for (int radius : new int[]{2, 3, 4}) {
            for (int direction = 0; direction < 8; direction++) {
                double angle = direction * (Math.PI / 4.0D);
                int x = (int)Math.floor(npc.getX() + Math.cos(angle) * radius);
                int z = (int)Math.floor(npc.getZ() + Math.sin(angle) * radius);
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                BlockPos probe = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(probe)) continue;

                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos feet = probe.offset(0, dy, 0);
                    if (!isSafeRangedStand(level, feet)
                            || !level.getWorldBorder().isWithinBounds(feet)) continue;
                    Path path = npc.getNavigation().createPath(feet, 0);
                    if (path == null || !path.canReach()) continue;

                    Vec3 candidateCenter = new Vec3(
                            feet.getX() + 0.5D, feet.getY() + 0.9D, feet.getZ() + 0.5D);
                    double clearance = distanceToSegment(candidateCenter, lineStart, lineEnd);
                    if (clearance < 2.5D) continue;

                    double travel = npc.distanceToSqr(
                            feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D);
                    double score = travel + path.getNodeCount() * 0.25D
                            - Math.min(8.0D, clearance) * 2.5D;
                    if (score < bestScore) {
                        best = feet.immutable();
                        bestScore = score;
                    }
                }
            }
        }
        return best;
    }

    private static double distanceToSegment(Vec3 point, Vec3 start, Vec3 end) {
        Vec3 segment = end.subtract(start);
        double lengthSquared = segment.lengthSqr();
        if (lengthSquared < 1.0E-8D) return point.distanceTo(start);
        double projection = point.subtract(start).dot(segment) / lengthSquared;
        double clamped = Math.max(0.0D, Math.min(1.0D, projection));
        return point.distanceTo(start.add(segment.scale(clamped)));
    }

    private static BlockPos readProjectileDodgeTarget(NpcProfile profile) {
        if (profile.structureSites == null) return null;
        String value = profile.structureSites.get(PROJECTILE_DODGE_TARGET);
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
