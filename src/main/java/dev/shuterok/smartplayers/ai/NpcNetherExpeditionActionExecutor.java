package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import dev.shuterok.smartplayers.sim.NpcNetherExpedition;
import net.minecraft.server.level.ServerLevel;

/** Executes the long-running Nether expedition state machine selected by the goal planner. */
public final class NpcNetherExpeditionActionExecutor {
    private static final long EXPEDITION_TIMEOUT = 1_200L;

    private NpcNetherExpeditionActionExecutor() {
    }

    public static NpcActionExecutor.Result execute(
            ServerLevel level,
            SmartPlayerEntity npc,
            NpcProfile profile,
            SmartPlayersSavedData data,
            long now,
            String goalId
    ) {
        if (!"nether_expedition".equals(goalId)
                || !NpcNetherExpedition.needsExecution(level, profile)) {
            return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED,
                    null, "Nether expedition is not selected or not ready");
        }

        NpcNetherExpedition.tickLive(level, npc, profile, now);
        data.changed();
        NpcTaskPlanner.renew(profile, now, EXPEDITION_TIMEOUT);
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING,
                null, "Nether expedition advanced its persistent state machine");
    }
}
