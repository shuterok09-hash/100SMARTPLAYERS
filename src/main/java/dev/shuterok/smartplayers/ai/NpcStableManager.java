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
import java.util.List;

/**
 * Uses real vanilla breeding behaviour in the constructed stable pen. NPC feed is consumed
 * from the saved inventory and both actual Animal entities enter vanilla love state; their
 * normal BreedGoal creates and finalizes offspring. No animals or feed are synthesized.
 */
public final class NpcStableManager {
    private static final long WORK_INTERVAL_TICKS = 1_200L;
    private static final long RETRY_TICKS = 200L;
    private static final double PEN_RADIUS = 3.5D;
    private static final List<String> FEEDS = List.of(
            "minecraft:wheat", "minecraft:carrot", "minecraft:potato",
            "minecraft:beetroot", "minecraft:wheat_seeds", "minecraft:melon_seeds",
            "minecraft:pumpkin_seeds", "minecraft:beetroot_seeds"
    );

    private record BreedingPair(Animal first, Animal second, String feedId) {
    }

    private NpcStableManager() {
    }

    public static BlockPos workPosition(NpcProfile profile) {
        return NpcSettlementBuilder.facilityWorkPosition(profile, "stable");
    }

    public static boolean canWork(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || !profile.alive
                || !NpcSettlementBuilder.hasBuiltFacility(profile, "stable")) return false;
        long now = level.getGameTime();
        if (profile.taskCooldowns != null
                && now < profile.taskCooldowns.getOrDefault("stable_breeding_next_tick", 0L)) return false;
        return findBreedingPair(level, profile) != null;
    }

    public static boolean workAtStable(ServerLevel level, NpcProfile profile) {
        if (!canWork(level, profile)) return false;
        BreedingPair pair = findBreedingPair(level, profile);
        if (pair == null || !profile.takeItem(pair.feedId(), 2)) return false;

        pair.first().setInLove(null);
        pair.second().setInLove(null);
        long now = level.getGameTime();
        if (pair.first().isInLove() && pair.second().isInLove()) {
            if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.LinkedHashMap<>();
            profile.taskCooldowns.put("stable_breeding_next_tick", now + WORK_INTERVAL_TICKS);
            profile.lastAction = "fed two " + pair.first().getName().getString()
                    + " in the stable; vanilla breeding behaviour is active";
            return true;
        }

        pair.first().resetLove();
        pair.second().resetLove();
        profile.addItem(pair.feedId(), 2);
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.LinkedHashMap<>();
        profile.taskCooldowns.put("stable_breeding_next_tick", now + RETRY_TICKS);
        return false;
    }

    private static BreedingPair findBreedingPair(ServerLevel level, NpcProfile profile) {
        BlockPos base = NpcSettlementBuilder.facilityPosition(profile, "stable");
        if (base == null || !level.hasChunkAt(base)) return null;
        var bounds = new net.minecraft.world.phys.AABB(
                base.getX() - PEN_RADIUS, base.getY() - 2.0D, base.getZ() - PEN_RADIUS,
                base.getX() + PEN_RADIUS + 1.0D, base.getY() + 4.0D,
                base.getZ() + PEN_RADIUS + 1.0D);

        List<Animal> livestock = new ArrayList<>(level.getEntitiesOfClass(Animal.class, bounds,
                animal -> animal.isAlive() && !animal.isBaby() && animal.canFallInLove()
                        && !animal.isInLove() && level.hasChunkAt(animal.blockPosition())));
        for (int firstIndex = 0; firstIndex < livestock.size(); firstIndex++) {
            Animal first = livestock.get(firstIndex);
            for (int secondIndex = firstIndex + 1; secondIndex < livestock.size(); secondIndex++) {
                Animal second = livestock.get(secondIndex);
                if (second.getType() != first.getType() || !second.canFallInLove() || second.isInLove()) continue;
                String feed = compatibleFeed(profile, first, second);
                if (!feed.isBlank()) return new BreedingPair(first, second, feed);
            }
        }
        return null;
    }

    private static String compatibleFeed(NpcProfile profile, Animal first, Animal second) {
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
