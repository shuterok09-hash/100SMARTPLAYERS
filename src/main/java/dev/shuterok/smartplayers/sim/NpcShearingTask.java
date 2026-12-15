package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.pathfinder.Path;

/** Real sheep shearing for NPC home furnishing; wool always comes from a real sheep drop. */
public final class NpcShearingTask {
    private static final double SEARCH_RADIUS = 24.0D;
    private static final double SHEAR_REACH_SQUARED = 6.25D;
    private static final int SHEARS_MAX_DAMAGE = 238;

    private NpcShearingTask() {
    }

    /**
     * Returns true while the NPC is actively walking to or shearing a sheep.
     * Returns false when no reachable sheep exists so the main planner can choose other work.
     */
    public static boolean tick(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile) {
        if (level == null || npc == null || profile == null
                || !NpcHomeFurnishing.needsWool(profile)
                || NpcConstructionManager.active(profile)) return false;
        if (!NpcToolCrafting.ensureShears(profile)) return false;

        Sheep target = level.getEntitiesOfClass(Sheep.class,
                        npc.getBoundingBox().inflate(SEARCH_RADIUS),
                        sheep -> sheep.isAlive() && sheep.readyForShearing())
                .stream()
                .filter(sheep -> {
                    double distance = npc.distanceToSqr(sheep);
                    if (distance <= SHEAR_REACH_SQUARED) return true;
                    Path path = npc.getNavigation().createPath(sheep, 0);
                    return path != null && path.canReach();
                })
                .min(java.util.Comparator.comparingDouble(npc::distanceToSqr))
                .orElse(null);

        if (target == null) return false;

        if (npc.distanceToSqr(target) > SHEAR_REACH_SQUARED) {
            Path current = npc.getNavigation().getPath();
            if (npc.getNavigation().isDone() || current == null
                    || !target.blockPosition().equals(current.getTarget())) {
                npc.getNavigation().moveTo(target, 1.0D);
            }
            if (npc.isNavigationStuck(target.blockPosition(), level.getGameTime())) {
                npc.getNavigation().stop();
                npc.resetNavigationProgress();
                profile.lastAction = "could not reach sheep; looking for another wool source";
                return false;
            }
            profile.lastAction = "walking to a sheep to collect wool for a bed";
            return true;
        }

        npc.getNavigation().stop();
        npc.resetNavigationProgress();
        ItemStack shears = new ItemStack(Items.SHEARS);
        // Keep the actual tool durability in the persistent profile inventory. The vanilla
        // The real sheep shear routine handles wool color, drops, sound and entity events.
        target.shear(level, SoundSource.PLAYERS, shears);
        NpcResourceLedger.recordPhysicalHarvest(
                SmartPlayersSavedData.get(level.getServer()), profile, "wool", 1, level.getGameTime());
        profile.shearsDamage++;
        if (profile.shearsDamage >= SHEARS_MAX_DAMAGE) {
            profile.takeItem("minecraft:shears", 1);
            profile.shearsDamage = 0;
            profile.lastAction = "broke the shears after collecting wool";
        } else {
            profile.lastAction = "sheared a sheep for home bedding wool";
        }
        return true;
    }
}
