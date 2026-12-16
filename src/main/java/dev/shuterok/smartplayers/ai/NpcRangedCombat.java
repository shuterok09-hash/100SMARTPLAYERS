package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.phys.Vec3;

/**
 * Uses real vanilla bow, arrow and projectile entities for NPC ranged combat.
 * Inventory, ammunition, weapon durability and cooldown are persisted on the NPC profile.
 */
public final class NpcRangedCombat {
    private static final String NEXT_ATTACK = "ranged_combat_next_tick";
    private static final long ATTACK_COOLDOWN_TICKS = 20L;
    private static final double MIN_RANGE_SQUARED = 16.0D;
    private static final double MAX_RANGE_SQUARED = 2_304.0D;
    private static final double ARROW_SPEED = 3.0D;
    private static final double ARROW_GRAVITY = 0.05D;
    private static final double MAX_LEAD_TICKS = 18.0D;

    private NpcRangedCombat() {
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

    /**
     * Computes a ballistic aim vector using the target's current velocity.
     * The intercept time is solved from |relativePosition + velocity * t| = speed * t;
     * a bounded gravity correction then raises the aim point for the vanilla arrow arc.
     */
    public static Vec3 predictedAimVector(Vec3 shooter, Vec3 target,
                                          Vec3 targetVelocity, double projectileSpeed) {
        if (shooter == null || target == null || targetVelocity == null
                || !Double.isFinite(projectileSpeed) || projectileSpeed <= 0.0D) {
            return target == null || shooter == null ? Vec3.ZERO : target.subtract(shooter);
        }

        Vec3 relative = target.subtract(shooter);
        double flightTicks = estimateInterceptTicks(relative, targetVelocity, projectileSpeed);
        Vec3 futureTarget = target.add(targetVelocity.scale(flightTicks));
        Vec3 aim = futureTarget.subtract(shooter);
        double gravityCompensation = 0.5D * ARROW_GRAVITY * flightTicks * flightTicks;
        return aim.add(0.0D, gravityCompensation, 0.0D);
    }

    /** Exposed for deterministic tests and combat diagnostics. */
    public static double estimateInterceptTicks(Vec3 relativePosition,
                                                Vec3 targetVelocity, double projectileSpeed) {
        if (relativePosition == null || targetVelocity == null
                || !Double.isFinite(projectileSpeed) || projectileSpeed <= 0.0D) return 0.0D;

        double a = targetVelocity.lengthSqr() - projectileSpeed * projectileSpeed;
        double b = 2.0D * relativePosition.dot(targetVelocity);
        double c = relativePosition.lengthSqr();
        double result = Double.NaN;

        if (Math.abs(a) < 1.0E-8D) {
            if (Math.abs(b) > 1.0E-8D) {
                double candidate = -c / b;
                if (candidate > 0.0D) result = candidate;
            }
        } else {
            double discriminant = b * b - 4.0D * a * c;
            if (discriminant >= 0.0D && Double.isFinite(discriminant)) {
                double root = Math.sqrt(discriminant);
                double first = (-b - root) / (2.0D * a);
                double second = (-b + root) / (2.0D * a);
                if (first > 0.0D) result = first;
                if (second > 0.0D && (!Double.isFinite(result) || second < result)) {
                    result = second;
                }
            }
        }

        if (!Double.isFinite(result) || result <= 0.0D) {
            result = Math.sqrt(c) / projectileSpeed;
        }
        return Math.max(0.0D, Math.min(MAX_LEAD_TICKS, result));
    }

    /** True when the NPC owns a usable bow and personal arrow ammunition. */
    public static boolean hasUsableBow(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || profile.countItem("minecraft:arrow") <= 0
                || profile.richInventory == null) return false;
        for (NpcStoredStack stored : profile.richInventory) {
            if (stored == null || !stored.isValid() || !"minecraft:bow".equals(stored.itemId)) continue;
            ItemStack bow = stored.toItemStack(level.registryAccess());
            if (!bow.isEmpty() && bow.is(Items.BOW)
                    && bow.getDamageValue() < bow.getMaxDamage() - 1) return true;
        }
        return false;
    }

    public static boolean tryFire(ServerLevel level, SmartPlayerEntity npc, NpcProfile profile,
                                  LivingEntity target, long now) {
        if (level == null || npc == null || profile == null || !(target instanceof Enemy)
                || !npc.isAlive() || !target.isAlive() || target.level() != level
                || profile.countItem("minecraft:arrow") <= 0
                || profile.taskCooldowns == null
                || now < profile.taskCooldowns.getOrDefault(NEXT_ATTACK, 0L)) return false;

        double distanceSquared = npc.distanceToSqr(target);
        if (distanceSquared < MIN_RANGE_SQUARED || distanceSquared > MAX_RANGE_SQUARED
                || !npc.hasLineOfSight(target)
                || NpcCombatAttackTiming.shouldDelayRangedAttack(npc, profile, target)) return false;
        if (profile.richInventory == null || profile.richInventory.isEmpty()) return false;

        int bowIndex = -1;
        ItemStack bow = ItemStack.EMPTY;
        for (int index = 0; index < profile.richInventory.size(); index++) {
            NpcStoredStack stored = profile.richInventory.get(index);
            if (stored == null || !stored.isValid() || !"minecraft:bow".equals(stored.itemId)) continue;
            ItemStack candidate = stored.toItemStack(level.registryAccess());
            if (!candidate.isEmpty() && candidate.is(Items.BOW)
                    && candidate.getDamageValue() < candidate.getMaxDamage()) {
                bowIndex = index;
                bow = candidate;
                break;
            }
        }
        if (bowIndex < 0) return false;

        int power = enchantmentLevel(level, bow, Enchantments.POWER);
        int flame = enchantmentLevel(level, bow, Enchantments.FLAME);
        int infinity = enchantmentLevel(level, bow, Enchantments.INFINITY);

        ItemStack damagedBow = bow.copy();
        int durabilityCost = Math.max(0,
                EnchantmentHelper.processDurabilityChange(level, bow, 1));
        damagedBow.setDamageValue(damagedBow.getDamageValue() + durabilityCost);
        String damagedBowData = damagedBow.getDamageValue() >= damagedBow.getMaxDamage()
                ? "" : NpcStoredStack.encodeSingle(damagedBow, level.registryAccess());
        if (damagedBow.getDamageValue() < damagedBow.getMaxDamage() && damagedBowData.isBlank()) return false;

        Vec3 origin = npc.getEyePosition();
        Vec3 targetPoint = target.getBoundingBox().getCenter();
        // Lead moving targets instead of shooting at the position they occupied
        // when this brain tick began. The intercept solver also compensates for
        // arrow drop over the predicted flight time.
        Vec3 aim = predictedAimVector(origin, targetPoint, target.getDeltaMovement(), ARROW_SPEED);

        Arrow arrow = new Arrow(level, npc, new ItemStack(Items.ARROW), bow.copy());
        arrow.setPos(origin.x, origin.y, origin.z);
        arrow.setOwner(npc);
        // Fully drawn vanilla bow base damage plus the vanilla Power level bonus.
        arrow.setBaseDamage(4.5D + power * 0.5D);
        if (flame > 0) arrow.igniteForSeconds(5.0F);
        arrow.shoot(aim.x, aim.y, aim.z, (float) ARROW_SPEED, 0.0F);

        // Add the projectile first; no ammo or durability is charged if the server refuses it.
        if (!level.addFreshEntity(arrow)) return false;
        // Infinity still requires one arrow in inventory, as in vanilla, but does not
        // consume it after the shot has been accepted by the server.
        if (infinity <= 0 && !profile.takeItem("minecraft:arrow", 1)) {
            arrow.discard();
            return false;
        }

        if (damagedBow.getDamageValue() >= damagedBow.getMaxDamage()) {
            profile.richInventory.remove(bowIndex);
        } else {
            NpcStoredStack stored = profile.richInventory.get(bowIndex);
            stored.damage = damagedBow.getDamageValue();
            stored.stackData = damagedBowData;
        }

        profile.taskCooldowns.put(NEXT_ATTACK, now + ATTACK_COOLDOWN_TICKS);
        profile.lastAction = "fired a real bow at " + target.getName().getString();
        npc.setDropChance(net.minecraft.world.entity.EquipmentSlot.MAINHAND, 0.0F);
        if (damagedBow.getDamageValue() < damagedBow.getMaxDamage()) {
            npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, damagedBow.copy());
        }
        npc.swing(InteractionHand.MAIN_HAND, bow.getAttackAnimation(), true);
        return true;
    }
}
