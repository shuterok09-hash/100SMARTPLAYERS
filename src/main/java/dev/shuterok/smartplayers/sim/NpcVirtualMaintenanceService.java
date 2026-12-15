package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.ai.NpcStrategicPlanner;

/**
 * Pre-decision preparation for virtual/off-screen NPCs.
 *
 * It mirrors the non-physical equipment and strategic maintenance performed before live
 * goal ranking, but never touches an entity or a block in the world.
 */
public final class NpcVirtualMaintenanceService {
    private NpcVirtualMaintenanceService() {
    }

    public static boolean prepare(NpcProfile profile, long now) {
        if (profile == null) return false;
        boolean changed = NpcStrategicPlanner.refresh(profile, now);
        NpcToolCrafting.craftBestTool(profile);
        NpcArmorCrafting.craftBestArmor(profile);
        changed |= NpcStrategicPlanner.refresh(profile, now);
        return changed;
    }
}
