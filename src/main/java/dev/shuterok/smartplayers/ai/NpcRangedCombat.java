package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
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

    private NpcRangedCombat() {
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
                || !npc.hasLineOfSight(target)) return false;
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

        ItemStack damagedBow = bow.copy();
        damagedBow.setDamageValue(damagedBow.getDamageValue() + 1);
        String damagedBowData = damagedBow.getDamageValue() >= damagedBow.getMaxDamage()
                ? "" : NpcStoredStack.encodeSingle(damagedBow, level.registryAccess());
        if (damagedBow.getDamageValue() < damagedBow.getMaxDamage() && damagedBowData.isBlank()) return false;

        Vec3 origin = npc.getEyePosition();
        Vec3 targetPoint = target.getBoundingBox().getCenter();
        Vec3 aim = targetPoint.subtract(origin);
        double horizontalDistance = Math.sqrt(aim.x * aim.x + aim.z * aim.z);
        aim = aim.add(0.0D, horizontalDistance * 0.045D, 0.0D);

        Arrow arrow = new Arrow(level, npc, new ItemStack(Items.ARROW), bow.copy());
        arrow.setPos(origin.x, origin.y, origin.z);
        arrow.setOwner(npc);
        arrow.setBaseDamage(2.0D);
        arrow.shoot(aim.x, aim.y, aim.z, 3.0F, 0.0F);

        // Add the projectile first; no ammo or durability is charged if the server refuses it.
        if (!level.addFreshEntity(arrow)) return false;
        if (!profile.takeItem("minecraft:arrow", 1)) {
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
        npc.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, bow.copy());
        npc.swing(InteractionHand.MAIN_HAND, bow.getAttackAnimation(), true);
        return true;
    }
}
