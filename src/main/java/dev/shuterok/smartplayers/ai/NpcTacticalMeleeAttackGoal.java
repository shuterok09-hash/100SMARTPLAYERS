package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;

/** Vanilla navigation and reach checks, with an individual tactical strike gate. */
public final class NpcTacticalMeleeAttackGoal extends MeleeAttackGoal {
    private final SmartPlayerEntity npc;

    public NpcTacticalMeleeAttackGoal(SmartPlayerEntity npc, double speed, boolean followUnseen) {
        super(npc, speed, followUnseen);
        this.npc = npc;
    }

    @Override
    public void tick() {
        if (npc.level() instanceof ServerLevel level) {
            NpcProfile profile = SmartPlayersSavedData.get(level.getServer())
                    .profile(npc.getUUID().toString());
            LivingEntity target = npc.getTarget();
            long now = level.getGameTime();
            if (target != null && target.isAlive()
                    && (NpcCombatTactics.isNavigatingToCombatPosition(npc, profile, target, now)
                        || NpcCombatEnvironmentTactics.isNavigatingToCombatPosition(npc, profile, target))) {
                // Keep facing the opponent, but let the chosen tactical route own the
                // navigator until it reaches its destination. Ordinary MeleeAttackGoal
                // path refreshes otherwise overwrite cover, flank and retreat movement.
                npc.getLookControl().setLookAt(target, 30.0F, 30.0F);
                return;
            }
        }
        super.tick();
    }

    @Override
    protected void checkAndPerformAttack(LivingEntity target) {
        if (npc.level() instanceof ServerLevel level) {
            NpcProfile profile = SmartPlayersSavedData.get(level.getServer())
                    .profile(npc.getUUID().toString());
            if (NpcCombatAttackTiming.shouldDelayMeleeAttack(
                    npc, profile, target, level.getGameTime())) return;
        }
        super.checkAndPerformAttack(target);
    }
}
