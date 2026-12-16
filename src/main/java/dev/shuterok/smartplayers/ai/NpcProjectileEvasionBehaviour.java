package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.declarative.MemoryCondition;
import net.minecraft.world.entity.projectile.Projectile;
import net.tslat.smartbrainlib.api.core.behaviour.base.ExtendedBehaviour;
import net.tslat.smartbrainlib.library.object.MemoryTest;
import net.tslat.smartbrainlib.registry.SBLMemoryTypes;
import net.tslat.smartbrainlib.util.BrainUtil;

import java.util.List;
import java.util.Set;

/**
 * High-priority reflex behaviour backed by SmartBrainLib's incoming-projectile sensor.
 * It runs in the brain's CORE activity, so projectile evasion is not delayed by the
 * ten-tick strategic/task-planning cadence in LiveNpcBrain.
 */
public final class NpcProjectileEvasionBehaviour extends ExtendedBehaviour<SmartPlayerEntity> {
    private static final MemoryTest MEMORY_REQUIREMENTS = MemoryTest.builder(1)
            .usesMemory(SBLMemoryTypes.INCOMING_PROJECTILES.get());

    @Override
    public Set<MemoryCondition<?, ?>> getMemoryRequirements() {
        return MEMORY_REQUIREMENTS;
    }

    @Override
    protected void tick(SmartPlayerEntity npc) {
        runReflex(npc);
    }

    /** Per-entity fallback for custom NPC categories that do not receive Mob's AI callback. */
    public static void runReflex(SmartPlayerEntity npc) {
        if (!(npc.level() instanceof ServerLevel level) || !npc.isAlive()) return;
        npc.markSmartBrainTick(level.getGameTime());

        List<Projectile> incoming = BrainUtil.memoryOrDefault(
                npc, SBLMemoryTypes.INCOMING_PROJECTILES.get(), List.of());
        if (incoming.isEmpty()) return;

        SmartPlayersSavedData data = SmartPlayersSavedData.get(level.getServer());
        NpcProfile profile = data.profile(npc.getUUID().toString());
        if (profile == null || !profile.alive) return;

        NpcCombatTactics.maintainProjectileEvasion(
                level, npc, profile, incoming, level.getGameTime());
    }
}
