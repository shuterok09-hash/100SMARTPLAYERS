package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.monster.hoglin.Hoglin;

/** Makes a hostile mob retaliate when an NPC deliberately engages it. */
public final class NpcCombatEngagement {
    private NpcCombatEngagement() {
    }

    /**
     * Claims an otherwise idle hostile mob for the NPC. Existing player or mob targets
     * are preserved, so NPCs do not steal fights from players or other entities.
     */
    public static boolean engageUnclaimedMonster(SmartPlayerEntity npc, Monster monster) {
        return engageUnclaimedEnemy(npc, monster);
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
            hoglin.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, npc);
            return hoglin.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                    .filter(target -> target == npc).isPresent();
        }

        LivingEntity currentTarget = enemy.getTarget();
        if (currentTarget != null && currentTarget.isAlive()) return currentTarget == npc;
        enemy.setTarget(npc);
        return enemy.getTarget() == npc;
    }
}
