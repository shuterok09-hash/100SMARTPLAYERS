package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcClanEngine;
import dev.shuterok.smartplayers.sim.NpcDimensionPolicy;
import dev.shuterok.smartplayers.sim.NpcRecipeCrafting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.piglin.Piglin;

/**
 * Bounded, context-aware target acquisition for combat and survival hunting.
 * Detection only assigns candidates; the combat executor still evaluates threats
 * and decides whether to fight, retreat or ignore them.
 */
public final class NpcTargetAcquisitionService {
    private NpcTargetAcquisitionService() {
    }

    static boolean acquireHostileTarget(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile, SmartPlayersSavedData data) {
        if (NpcWatchtowerDefense.acquireThreat(level, npc, profile)) return true;
        if (acquireNearbyHostile(level, npc, profile)) return true;
        if (NpcRecipeCrafting.needsLeather(profile)) {
            for (Animal animal : level.getEntitiesOfClass(Animal.class,
                    npc.getBoundingBox().inflate(18.0D),
                    candidate -> !candidate.isBaby()
                            && (BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType()).getPath().equals("cow")
                                || BuiltInRegistries.ENTITY_TYPE.getKey(candidate.getType()).getPath().equals("mooshroom"))
                            && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
                npc.setTarget(animal);
                profile.lastAction = "hunting a cow for leather needed by the enchanting hall";
                return true;
            }
        }
        int foodReserve = "hunter".equals(profile.profession) ? 8 : 2;
        boolean shouldHunt = profile.totalFood() < foodReserve
                && ("hunter".equals(profile.profession) || profile.hunger <= 65);
        if (shouldHunt) {
            double huntRadius = "hunter".equals(profile.profession) ? 14.0D : 10.0D;
            for (Animal animal : level.getEntitiesOfClass(Animal.class, npc.getBoundingBox().inflate(huntRadius),
                    candidate -> isHuntable(candidate)
                            && !NpcCombatTaskWatchdog.isRejected(profile,
                                    candidate.getUUID().toString(), level.getGameTime()))) {
                npc.setTarget(animal);
                profile.lastAction = "hunting for food";
                return true;
            }
        }

        // Nether-only acquisition for hostile Enemy classes outside Monster (Hoglins,
        // Ghasts and other flying/brain-driven threats). The Overworld keeps the proven
        // Monster target goal and the generic scan never selects ordinary Piglins.
        if (NpcDimensionPolicy.isNether(level.dimension().identifier().toString())) {
        for (Mob hostile : level.getEntitiesOfClass(Mob.class, npc.getBoundingBox().inflate(32.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && candidate instanceof Enemy
                        && !(candidate instanceof Monster)
                        && !(candidate instanceof Piglin)
                        && (candidate.getTarget() == null || candidate.getTarget() == npc)
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            npc.setTarget(hostile);
            profile.lastAction = "engaging hostile " + hostile.getName().getString();
            return true;
        }
        }

        for (SmartPlayerEntity other : level.getEntitiesOfClass(SmartPlayerEntity.class,
                npc.getBoundingBox().inflate(16.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            NpcProfile otherProfile = data.profile(other.getUUID().toString());
            if (otherProfile != null && NpcClanEngine.isHostileToNpc(data, profile, otherProfile)) {
                npc.setTarget(other);
                profile.lastAction = "fighting " + otherProfile.name;
                return true;
            }
        }

        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class,
                npc.getBoundingBox().inflate(14.0D), candidate -> !NpcCombatTaskWatchdog.isRejected(
                        profile, candidate.getUUID().toString(), level.getGameTime()))) {
            if (NpcClanEngine.isHostileToPlayer(data, profile, player.getUUID())) {
                npc.setTarget(player);
                profile.lastAction = "fighting " + player.getName().getString();
                return true;
            }
        }
        return false;
    }

    private static boolean acquireNearbyHostile(ServerLevel level, SmartPlayerEntity npc,
                                                  NpcProfile profile) {
        for (Mob hostile : level.getEntitiesOfClass(Mob.class, npc.getBoundingBox().inflate(10.0D),
                candidate -> candidate != npc && candidate.isAlive()
                        && candidate instanceof Enemy
                        && (candidate.getTarget() == null || candidate.getTarget() == npc)
                        && !NpcCombatTaskWatchdog.isRejected(profile,
                                candidate.getUUID().toString(), level.getGameTime()))) {
            boolean directThreat = hostile.getTarget() == npc;
            if (!directThreat && npc.distanceToSqr(hostile) > 9.0D) continue;
            NpcCombatEvaluator.Decision decision = NpcCombatEvaluator.evaluate(level, npc, hostile);
            if (decision == NpcCombatEvaluator.Decision.IGNORE) continue;
            npc.setTarget(hostile);
            profile.lastAction = decision == NpcCombatEvaluator.Decision.RETREAT
                    ? "noticed a dangerous hostile and prepared to retreat"
                    : "engaging a nearby hostile that is safe to fight";
            return true;
        }
        return false;
    }

    private static boolean isHuntable(Animal animal) {
        String id = BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType()).getPath();
        return !animal.isBaby() && ("cow".equals(id) || "mooshroom".equals(id)
                || "pig".equals(id) || "sheep".equals(id)
                || "chicken".equals(id) || "rabbit".equals(id));
    }

}
