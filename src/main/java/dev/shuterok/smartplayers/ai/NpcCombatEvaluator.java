package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Context-aware combat gate. Target acquisition and combat execution must pass through
 * this class instead of accepting every nearby Monster selected by vanilla AI.
 */
public final class NpcCombatEvaluator {
    public enum Decision {
        FIGHT,
        RETREAT,
        IGNORE
    }

    private static final double MAX_PASSIVE_ENGAGEMENT_DISTANCE_SQR = 9.0D;
    private static final double RIVER_ENGAGEMENT_DISTANCE_SQR = 4.0D;
    private static final double OUTMATCHED_RATIO = 1.25D;
    private static final double CRITICAL_HEALTH_FRACTION = 0.35D;

    private NpcCombatEvaluator() {
    }

    public static Decision evaluate(ServerLevel level, SmartPlayerEntity npc, Mob enemy) {
        if (level == null || npc == null || enemy == null || !npc.isAlive()
                || !enemy.isAlive() || !(enemy instanceof Enemy)) {
            return Decision.IGNORE;
        }

        boolean directThreat = enemy.getTarget() == npc;
        double distanceSquared = npc.distanceToSqr(enemy);
        double healthFraction = npc.getMaxHealth() <= 0.0F
                ? 0.0D : npc.getHealth() / npc.getMaxHealth();

        double npcPower = combatPower(npc);
        double enemyPower = combatPower(enemy);

        int additionalHostiles = level.getEntitiesOfClass(Mob.class,
                npc.getBoundingBox().inflate(6.0D),
                candidate -> candidate != npc && candidate != enemy
                        && candidate.isAlive() && candidate instanceof Enemy).size();
        enemyPower *= 1.0D + Math.min(3, additionalHostiles) * 0.18D;

        boolean enemyInWater = isInWater(enemy);
        boolean npcInWater = isInWater(npc);
        return assess(npcPower, enemyPower, healthFraction, directThreat,
                distanceSquared, enemyInWater, npcInWater);
    }

    /**
     * Pure decision function, exposed separately so the rules can be tested without
     * constructing a live Minecraft world.
     */
    public static Decision assess(double npcPower, double enemyPower, double healthFraction,
                                  boolean directThreat, double distanceSquared,
                                  boolean enemyInWater, boolean npcInWater) {
        if (!Double.isFinite(npcPower) || !Double.isFinite(enemyPower)
                || !Double.isFinite(healthFraction) || !Double.isFinite(distanceSquared)
                || npcPower <= 0.0D || enemyPower < 0.0D || distanceSquared < 0.0D) {
            return Decision.IGNORE;
        }

        // Do not leave a useful job to chase a mob swimming in a river. Water combat is
        // considered only when the mob is already attacking or is immediately adjacent.
        if ((enemyInWater != npcInWater) && !directThreat) {
            return Decision.IGNORE;
        }

        if (!directThreat && distanceSquared > MAX_PASSIVE_ENGAGEMENT_DISTANCE_SQR) {
            return Decision.IGNORE;
        }

        if (directThreat && healthFraction <= CRITICAL_HEALTH_FRACTION) {
            return Decision.RETREAT;
        }

        if (enemyPower > npcPower * OUTMATCHED_RATIO) {
            return directThreat || distanceSquared <= RIVER_ENGAGEMENT_DISTANCE_SQR
                    ? Decision.RETREAT : Decision.IGNORE;
        }

        // A non-aggressive enemy must be very close before it interrupts work.
        if (!directThreat && distanceSquared > RIVER_ENGAGEMENT_DISTANCE_SQR) {
            return Decision.IGNORE;
        }
        return Decision.FIGHT;
    }

    private static boolean isInWater(LivingEntity entity) {
        BlockPos feet = entity.blockPosition();
        return entity.level().getFluidState(feet).is(FluidTags.WATER)
                || entity.level().getFluidState(feet.above()).is(FluidTags.WATER);
    }

    public static double combatPower(LivingEntity entity) {
        if (entity == null || !entity.isAlive()) return 0.0D;
        double health = Math.max(0.0D, entity.getHealth());
        double armor = Math.max(0.0D, entity.getArmorValue());
        double attack = 1.0D;
        try {
            attack = Math.max(1.0D, entity.getAttributeValue(Attributes.ATTACK_DAMAGE));
        } catch (RuntimeException ignored) {
            // Some vanilla entities do not expose a melee attack attribute.
        }

        double score = health * 1.2D + armor * 3.0D + attack * 5.0D;
        String type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();
        if (switch (type) {
            case "skeleton", "stray", "pillager", "witch", "blaze", "ghast",
                    "shulker", "bogged", "illusioner" -> true;
            default -> false;
        }) {
            score += 12.0D; // Ranged pressure is dangerous even when melee damage is low.
        }
        return score;
    }

    /**
     * Find a loaded, dry, supported escape point that increases distance from the threat.
     * The method never requests a new chunk or breaks/place blocks while fleeing.
     */
    public static BlockPos findRetreatPosition(ServerLevel level, SmartPlayerEntity npc,
                                               LivingEntity threat) {
        if (level == null || npc == null || threat == null) return null;
        BlockPos origin = npc.blockPosition();
        BlockPos best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (int dx = -8; dx <= 8; dx++) {
            for (int dz = -8; dz <= 8; dz++) {
                if (dx * dx + dz * dz < 16 || dx * dx + dz * dz > 100) continue;
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                BlockPos column = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(column)) continue;

                BlockPos feet = level.getHeightmapPos(
                        Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
                BlockPos head = feet.above();
                BlockPos floor = feet.below();
                if (!level.hasChunkAt(feet) || !level.hasChunkAt(head) || !level.hasChunkAt(floor)
                        || !level.getWorldBorder().isWithinBounds(feet)
                        || !level.getFluidState(feet).isEmpty()
                        || !level.getFluidState(head).isEmpty()) continue;

                BlockState feetState = level.getBlockState(feet);
                BlockState headState = level.getBlockState(head);
                BlockState floorState = level.getBlockState(floor);
                if ((!feetState.isAir() && !feetState.getCollisionShape(level, feet).isEmpty())
                        || (!headState.isAir() && !headState.getCollisionShape(level, head).isEmpty())
                        || !floorState.isFaceSturdy(level, floor, Direction.UP)
                        || floorState.is(Blocks.MAGMA_BLOCK) || floorState.is(Blocks.CAMPFIRE)
                        || floorState.is(Blocks.CACTUS)) continue;

                Path path = npc.getNavigation().createPath(feet, 0);
                if (path == null || !path.canReach()) continue;

                double away = feet.distToCenterSqr(
                        threat.getX(), threat.getY(), threat.getZ());
                double travel = feet.distToCenterSqr(
                        npc.getX(), npc.getY(), npc.getZ());
                double score = away - travel * 0.35D;
                if (score > bestScore) {
                    best = feet.immutable();
                    bestScore = score;
                }
            }
        }
        return best;
    }
}
