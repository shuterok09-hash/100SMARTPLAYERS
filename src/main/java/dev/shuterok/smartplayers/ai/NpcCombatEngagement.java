package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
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

    /** Claims vanilla hostile Enemy implementations, including Hoglins which extend Animal. */
    public static boolean engageUnclaimedEnemy(SmartPlayerEntity npc, Mob enemy) {
        if (npc == null || !npc.isAlive() || enemy == null || !enemy.isAlive()
                || !(enemy instanceof Enemy)) return false;
        LivingEntity currentTarget = enemy.getTarget();
        if (currentTarget != null && currentTarget.isAlive()) return currentTarget == npc;

        // Hoglin is a Brain-driven Animal, not a regular Monster. Its getTarget() reads
        // Brain ATTACK_TARGET and Mob.setTarget() does not activate that Brain behavior.
        // Leave an idle Hoglin available for the NPC's real melee/ranged hit; vanilla
        // HoglinAi.wasHurtBy then records the attacker and starts its normal retaliation.
        if (enemy instanceof Hoglin) return true;

        enemy.setTarget(npc);
        return enemy.getTarget() == npc;
    }
}
