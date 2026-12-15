package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Monster;

/** Makes any vanilla hostile mob, including non-Monster Enemy implementations, retaliate. */
public final class NpcCombatEngagement {
    private NpcCombatEngagement() {
    }

    /**
     * Claims an otherwise idle hostile entity for the NPC. Existing player or mob targets
     * are preserved, so NPCs do not steal fights from players or other entities.
     *
     * Minecraft 26.4 Hoglin extends Animal and implements Enemy; it is not a Monster.
     * Accept Enemy here instead of relying on the Monster superclass hierarchy.
     */
    public static boolean engageUnclaimedEnemy(SmartPlayerEntity npc, LivingEntity hostile) {
        if (npc == null || !npc.isAlive() || !(hostile instanceof Mob mob)
                || !(hostile instanceof Enemy) || !hostile.isAlive()) return false;
        LivingEntity currentTarget = mob.getTarget();
        if (currentTarget != null && currentTarget.isAlive()) return currentTarget == npc;
        mob.setTarget(npc);
        return mob.getTarget() == npc;
    }

    /** Backward-compatible entry point for callers that specifically hold a Monster. */
    public static boolean engageUnclaimedMonster(SmartPlayerEntity npc, Monster monster) {
        return engageUnclaimedEnemy(npc, monster);
    }
}
