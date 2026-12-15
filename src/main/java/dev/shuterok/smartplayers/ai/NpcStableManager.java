package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.sim.NpcSettlementBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Uses real vanilla breeding behaviour in the constructed stable pen. NPC feed is consumed
 * from the saved inventory and both actual Animal entities enter vanilla love state; their
 * normal BreedGoal creates and finalizes offspring. No animals or feed are synthesized.
 */
public final class NpcStableManager {
    private static final long WORK_INTERVAL_TICKS = 1_200L;
    private static final double PEN_RADIUS = 3.5D;
    private static final List<String> FEEDS = List.of(
            "minecraft:wheat", "minecraft:carrot", "minecraft:potato",
            "minecraft:beetroot", "minecraft:wheat_seeds", "minecraft:melon_seeds",
            "minecraft:pumpkin_seeds", "minecraft:beetroot_seeds"
    );

    private NpcStableManager() {
    }

    public static boolean tick(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.alive
                || !NpcSettlementBuilder.hasBuiltFacility(profile, "stable")
                || profile.taskCooldowns == null) return false;
        long now = level.getGameTime();
        if (now < profile.taskCooldowns.getOrDefault("stable_breeding_next_tick", 0L)) return false;

        BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "stable");
        if (base == null || !level.hasChunkAt(base)) return false;
        var bounds = new net.minecraft.world.phys.AABB(
                base.getX() - PEN_RADIUS, base.getY() - 2.0D, base.getZ() - PEN_RADIUS,
                base.getX() + PEN_RADIUS + 1.0D, base.getY() + 4.0D,
                base.getZ() + PEN_RADIUS + 1.0D);

        List<Animal> livestock = level.getEntitiesOfClass(Animal.class, bounds,
                animal -> animal.isAlive() && !animal.isBaby() && animal.canFallInLove());
        livestock.sort(Comparator.comparingDouble(animal -> animal.distanceToSqr(
                base.getX() + 0.5D, base.getY() + 0.5D, base.getZ() + 0.5D)));

        for (int firstIndex = 0; firstIndex < livestock.size(); firstIndex++) {
            Animal first = livestock.get(firstIndex);
            if (first.isInLove() || !level.hasChunkAt(first.blockPosition())) continue;
            for (int secondIndex = firstIndex + 1; secondIndex < livestock.size(); secondIndex++) {
                Animal second = livestock.get(secondIndex);
                if (second.getType() != first.getType() || second.isInLove()
                        || !first.canMate(second) && !second.canFallInLove()) continue;

                String feedId = compatibleFeed(profile, first, second, level);
                if (feedId.isBlank() || !profile.takeItem(feedId, 2)) continue;

                first.setInLove(null);
                second.setInLove(null);
                if (first.isInLove() && second.isInLove()) {
                    profile.taskCooldowns.put("stable_breeding_next_tick", now + WORK_INTERVAL_TICKS);
                    profile.lastAction = "fed two " + first.getName().getString()
                            + " in the stable; vanilla breeding behaviour is active";
                    return true;
                }

                first.resetLove();
                second.resetLove();
                profile.addItem(feedId, 2);
            }
        }

        profile.taskCooldowns.put("stable_breeding_next_tick", now + 200L);
        return false;
    }

    private static String compatibleFeed(NpcProfile profile, Animal first, Animal second,
                                         ServerLevel level) {
        for (String itemId : FEEDS) {
            if (profile.countItem(itemId) < 2) continue;
            Item item;
            try {
                item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
            } catch (RuntimeException exception) {
                continue;
            }
            if (item == Items.AIR) continue;
            ItemStack sample = new ItemStack(item);
            if (first.isFood(sample) && second.isFood(sample)) return itemId;
        }
        return "";
    }
}
