package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.monster.Ghast;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Live ranged combat for NPCs without replacing their saved primary tool.
 * Bows remain real, component-bearing ItemStacks in the NPC inventory; projectiles
 * are real vanilla arrows and use the vanilla projectile collision/damage pipeline.
 */
public final class NpcRangedCombat {
    private static final String LAST_SHOT_TICK = "ranged_combat_last_shot";
    private static final long SHOT_INTERVAL = 28L;
    private static final double MAX_RANGE_SQUARED = 48.0D * 48.0D;

    private NpcRangedCombat() {
    }

    /**
     * @return true when this controller owns the current combat cycle.
     *         False leaves close-range melee and ordinary navigation to the combat AI.
     */
    public static boolean tick(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
                               SmartPlayersSavedData data, LivingEntity target, long now) {
        if (level == null || npc == null || profile == null || data == null || target == null
                || !npc.isAlive() || !target.isAlive() || !(target instanceof Enemy)) return false;

        double distanceSquared = npc.distanceToSqr(target);
        boolean airborneNetherTarget = target instanceof Ghast || target instanceof Blaze;
        if (!airborneNetherTarget && distanceSquared <= 12.0D * 12.0D) return false;

        NpcStoredStack storedBow = findOrPromoteBow(profile, level);
        if (storedBow == null) return false;
        if (profile.countItem("minecraft:arrow") <= 0) {
            profile.lastAction = "needs arrows before continuing ranged combat";
            return false;
        }

        ItemStack bow = storedBow.toItemStack(level.registryAccess());
        if (bow.isEmpty() || !bow.is(Items.BOW)) return false;
        npc.getLookControl().setLookAt(target, 30.0F, 30.0F);

        if (distanceSquared > MAX_RANGE_SQUARED || !npc.hasLineOfSight(target)) {
            if (distanceSquared > 9.0D * 9.0D) {
                npc.getNavigation().moveTo(target, 1.05D);
                profile.lastAction = "seeking a clear firing lane against " + target.getName().getString();
            } else {
                npc.getNavigation().stop();
                profile.lastAction = "waiting for a clear arrow trajectory";
            }
            return true;
        }

        npc.getNavigation().stop();
        long lastShot = readLong(profile, LAST_SHOT_TICK, Long.MIN_VALUE);
        if (now - lastShot < SHOT_INTERVAL) return true;

        int power = enchantmentLevel(level, bow, Enchantments.POWER);
        int flame = enchantmentLevel(level, bow, Enchantments.FLAME);
        int infinity = enchantmentLevel(level, bow, Enchantments.INFINITY);
        ItemStack arrowStack = new ItemStack(Items.ARROW);
        Arrow arrow = new Arrow(level, npc, arrowStack, bow.copy());
        Vec3 origin = npc.getEyePosition();
        Vec3 aim = target.position().add(0.0D, target.getBbHeight() * 0.36D, 0.0D);
        Vec3 delta = aim.subtract(origin);
        double horizontalDistance = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        double compensatedY = delta.y + horizontalDistance * 0.20D;
        arrow.setBaseDamage(2.0D + power * 0.5D);
        if (flame > 0) arrow.igniteForSeconds(5.0F);
        arrow.shoot(delta.x, compensatedY, delta.z, 3.0F, 1.0F);

        if (!level.addFreshEntity(arrow)) return true;
        if (infinity <= 0 && !profile.takeItem("minecraft:arrow", 1)) {
            arrow.discard();
            return true;
        }

        int durabilityCost = Math.max(0, EnchantmentHelper.processDurabilityChange(level, bow, 1));
        int nextDamage = bow.getDamageValue() + durabilityCost;
        if (nextDamage >= bow.getMaxDamage()) {
            profile.richInventory.remove(storedBow);
            profile.lastAction = "broke the bow after firing the last shot";
        } else {
            bow.setDamageValue(nextDamage);
            storedBow.damage = nextDamage;
            storedBow.stackData = NpcStoredStack.encodeSingle(bow, level.registryAccess());
            profile.lastAction = "fired a real enchanted arrow at " + target.getName().getString();
        }

        writeLong(profile, LAST_SHOT_TICK, now);
        data.changed();
        return true;
    }

    private static NpcStoredStack findOrPromoteBow(NpcProfile profile, ServerLevel level) {
        if (profile.richInventory != null) {
            for (NpcStoredStack stored : profile.richInventory) {
                if (stored == null || !stored.isValid() || !"minecraft:bow".equals(stored.itemId)) continue;
                ItemStack stack = stored.toItemStack(level.registryAccess());
                if (!stack.isEmpty() && stack.is(Items.BOW)) return stored;
            }
        }

        // Old saves or external integrations may store an uncomponented bow in the legacy map.
        if (profile.countItem("minecraft:bow") > 0 && profile.takeItem("minecraft:bow", 1)) {
            if (profile.addStack(new ItemStack(Items.BOW), level.registryAccess()) == 1
                    && profile.richInventory != null) {
                for (NpcStoredStack stored : profile.richInventory) {
                    if (stored != null && "minecraft:bow".equals(stored.itemId)) return stored;
                }
            }
            profile.addItem("minecraft:bow", 1);
        }
        return null;
    }

    private static int enchantmentLevel(ServerLevel level, ItemStack stack,
                                        net.minecraft.resources.ResourceKey<Enchantment> key) {
        try {
            Holder<Enchantment> enchantment = level.registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(key);
            return EnchantmentHelper.getEnchantmentsForCrafting(stack).getLevel(enchantment);
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static long readLong(NpcProfile profile, String key, long fallback) {
        if (profile.structureSites == null) return fallback;
        try {
            return Long.parseLong(profile.structureSites.getOrDefault(key, Long.toString(fallback)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static void writeLong(NpcProfile profile, String key, long value) {
        if (profile.structureSites == null) profile.structureSites = new java.util.LinkedHashMap<>();
        profile.structureSites.put(key, Long.toString(value));
    }
}
