package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;

/** Makes a hostile mob retaliate when an NPC deliberately engages it. */
public final class NpcCombatEngagement {
    private NpcCombatEngagement() {
    }

    /**
     * Claims an otherwise idle hostile mob for the NPC. Existing player or mob targets
     * are preserved, so NPCs do not steal fights from players or other entities.
     */
    public static boolean engageUnclaimedMonster(SmartPlayerEntity npc, Monster monster) {
        if (npc == null || !npc.isAlive() || monster == null || !monster.isAlive()) return false;
        LivingEntity currentTarget = monster.getTarget();
        if (currentTarget != null && currentTarget.isAlive()) return currentTarget == npc;
        monster.setTarget(npc);
        return monster.getTarget() == npc;
    }
}
