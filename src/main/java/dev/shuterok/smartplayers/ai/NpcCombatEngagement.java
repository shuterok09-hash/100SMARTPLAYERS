package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** Makes a hostile mob retaliate when an NPC deliberately engages it. */
public final class NpcCombatEngagement {
    // Weak entity keys survive Brain target clearing but are released as Hoglins unload/die.
    private static final Map<Hoglin, UUID> HOG_LIN_TARGETS = new WeakHashMap<>();

    private NpcCombatEngagement() {
    }

    /**
     * Claims an otherwise idle hostile mob for the NPC. Existing player or mob targets
     * are preserved, so NPCs do not steal fights from players or other entities.
     */
    public static boolean engageUnclaimedMonster(SmartPlayerEntity npc, Monster monster) {
        return engageUnclaimedEnemy(npc, monster);
    }

    /**
     * Reasserts a deliberate NPC-vs-Hoglin engagement after the Hoglin's own Brain tick.
     * Vanilla Hoglin sensors only accept players and piglins as candidates, so they can clear
     * an otherwise valid SmartPlayerEntity target before the NPC's slower scheduled brain runs.
     */
    /** Reasserts tracked Hoglin fights after every loaded level has completed its tick. */
    public static void retainTrackedHoglinTargets(net.minecraft.server.MinecraftServer server) {
        if (server == null || HOG_LIN_TARGETS.isEmpty()) return;
        for (Hoglin hoglin : new java.util.ArrayList<>(HOG_LIN_TARGETS.keySet())) {
            if (hoglin == null || !(hoglin.level() instanceof ServerLevel level)
                    || level.getServer() != server) continue;
            retainHoglinBrainTarget(hoglin);
        }
    }

    public static void retainHoglinBrainTarget(Hoglin hoglin) {
        if (hoglin == null || !hoglin.isAlive()
                || !(hoglin.level() instanceof ServerLevel level)) return;

        UUID targetId = HOG_LIN_TARGETS.get(hoglin);
        if (targetId == null && hoglin.getTarget() instanceof SmartPlayerEntity currentNpc) {
            targetId = currentNpc.getUUID();
            HOG_LIN_TARGETS.put(hoglin, targetId);
        }
        if (targetId == null) return;

        if (!(level.getEntity(targetId) instanceof SmartPlayerEntity npc) || !npc.isAlive()) {
            HOG_LIN_TARGETS.remove(hoglin);
            return;
        }
        if (npc.getTarget() != null && npc.getTarget() != hoglin) {
            // The NPC deliberately selected a different combat target.
            HOG_LIN_TARGETS.remove(hoglin);
            return;
        }

        LivingEntity brainTarget = hoglin.getBrain()
                .getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
        if (brainTarget != null && brainTarget.isAlive() && brainTarget != npc) {
            HOG_LIN_TARGETS.remove(hoglin);
            return;
        }

        // HoglinAi may clear its memory every sensor pass because SmartPlayerEntity is
        // not a vanilla Player/Piglin. Reassert both sides of the combat pair after AI ticks.
        npc.setTarget(hoglin);
        hoglin.setTarget(npc);
        hoglin.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, npc);
    }

    /** Claims vanilla hostile Enemy implementations, including Brain-driven Hoglins. */
    public static boolean engageUnclaimedEnemy(SmartPlayerEntity npc, Mob enemy) {
        if (npc == null || !npc.isAlive() || enemy == null || !enemy.isAlive()
                || !(enemy instanceof Enemy)) return false;

        // Hoglins store their combat target in Brain memory, not Mob.target. Setting
        // ATTACK_TARGET is the same vanilla state consumed by HoglinAi's fight activity.
        if (enemy instanceof Hoglin hoglin) {
            LivingEntity brainTarget = hoglin.getBrain()
                    .getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
            if (brainTarget != null && brainTarget.isAlive()) return brainTarget == npc;
            LivingEntity mobTarget = hoglin.getTarget();
            if (mobTarget != null && mobTarget.isAlive() && mobTarget != npc) return false;

            // Keep both the Mob target field and the vanilla Brain memory aligned. HoglinAi
            // validates its ATTACK_TARGET during Brain ticks, so the post-tick hook below
            // restores this explicit NPC engagement after the vanilla sensor pass.
            hoglin.setTarget(npc);
            hoglin.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, npc);
            boolean engaged = hoglin.getTarget() == npc
                    && hoglin.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                        .filter(target -> target == npc).isPresent();
            if (engaged) HOG_LIN_TARGETS.put(hoglin, npc.getUUID());
            return engaged;
        }

        LivingEntity currentTarget = enemy.getTarget();
        if (currentTarget != null && currentTarget.isAlive()) return currentTarget == npc;
        enemy.setTarget(npc);
        return enemy.getTarget() == npc;
    }
}
