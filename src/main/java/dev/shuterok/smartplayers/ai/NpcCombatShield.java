package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Uses a real off-hand vanilla shield while retaining the authoritative item in
 * the NPC's component-preserving personal inventory. Its durability is synced
 * back before a save/death snapshot can lose the wear.
 */
public final class NpcCombatShield {
    private static final String EQUIPPED_MARKER = "combat_shield_equipped";
    private static final String BLOCK_UNTIL = "combat_shield_block_until";
    private static final String COUNTER_UNTIL = "combat_shield_counter_until";

    private NpcCombatShield() {
    }

    /** Returns true when the profile inventory was changed by equipping or syncing. */
    public static boolean maintain(SmartPlayerEntity npc, NpcProfile profile,
                                   LivingEntity threat, long now) {
        if (npc == null || profile == null || !(npc.level() instanceof ServerLevel level)
                || !npc.isAlive()) return false;
        if (profile.structureSites == null) profile.structureSites = new java.util.HashMap<>();

        boolean changed = equipIfAvailable(level, npc, profile);
        changed |= syncInventory(npc, profile, level);

        ItemStack shield = npc.getOffhandItem();
        if (!shield.is(Items.SHIELD) || threat == null || !threat.isAlive()
                || threat.level() != level || !shouldBlock(npc, threat)
                || (isRangedWeapon(npc.getMainHandItem()) && isRangedWeapon(threat.getMainHandItem()))) {
            stopBlocking(npc);
            return clearSchedule(profile) || changed;
        }

        npc.getLookControl().setLookAt(threat, 30.0F, 30.0F);
        long counterUntil = readTick(profile, COUNTER_UNTIL);
        if (now < counterUntil) {
            // A deliberate opening lets the vanilla melee goal or ranged brain attack.
            stopBlocking(npc);
            return changed;
        }

        if (npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD)) {
            long blockUntil = readTick(profile, BLOCK_UNTIL);
            if (now < blockUntil) return changed;

            // Do not turn a shield into an infinite turtle stance. After a short
            // defensive window, lower it long enough to make a real counterattack.
            stopBlocking(npc);
            writeTick(profile, BLOCK_UNTIL, 0L);
            writeTick(profile, COUNTER_UNTIL, now + counterWindow(profile));
            return true;
        }

        if (!npc.isUsingItem() || !npc.getUseItem().is(Items.SHIELD)) {
            npc.startUsingItem(InteractionHand.OFF_HAND);
            writeTick(profile, BLOCK_UNTIL, now + blockWindow(profile));
            writeTick(profile, COUNTER_UNTIL, 0L);
            return true;
        }
        return changed;
    }

    /** Sync shield state on ordinary damage events as well as the slower brain tick. */
    public static boolean syncEquipment(SmartPlayerEntity npc, NpcProfile profile) {
        return npc != null && profile != null && npc.level() instanceof ServerLevel level
                && syncInventory(npc, profile, level);
    }

    public static void stopBlocking(SmartPlayerEntity npc) {
        if (npc != null && npc.isUsingItem() && npc.getUseItem().is(Items.SHIELD)) {
            npc.stopUsingItem();
        }
    }

    private static boolean isRangedWeapon(ItemStack stack) {
        return stack.is(Items.BOW) || stack.is(Items.CROSSBOW) || stack.is(Items.TRIDENT);
    }

    private static boolean shouldBlock(SmartPlayerEntity npc, LivingEntity threat) {
        double distanceSquared = npc.distanceToSqr(threat);
        boolean rangedWeapon = threat.getMainHandItem().is(Items.BOW)
                || threat.getMainHandItem().is(Items.CROSSBOW)
                || threat.getMainHandItem().is(Items.TRIDENT);
        if (rangedWeapon && distanceSquared <= 144.0D && npc.hasLineOfSight(threat)) return true;

        if (distanceSquared > 16.0D) return false;
        Vec3 towardNpc = npc.position().subtract(threat.position());
        double closingSpeed = towardNpc.lengthSqr() < 1.0E-6D ? 0.0D
                : threat.getDeltaMovement().dot(towardNpc.normalize());
        boolean engagedAtContact = threat instanceof Mob mob && mob.getTarget() == npc
                && distanceSquared <= 9.0D;
        boolean recentlyHit = npc.getLastHurtByMob() == threat;
        return engagedAtContact || recentlyHit || closingSpeed >= 0.035D;
    }

    private static long blockWindow(NpcProfile profile) {
        int risk = NpcIndividualStrategy.traits(profile).riskTolerance();
        return Math.max(8L, Math.min(20L, 10L + (50L - risk) / 5L));
    }

    private static long counterWindow(NpcProfile profile) {
        int risk = NpcIndividualStrategy.traits(profile).riskTolerance();
        return Math.max(5L, Math.min(18L, 10L + (risk - 50L) / 4L));
    }

    private static long readTick(NpcProfile profile, String key) {
        if (profile.taskCooldowns == null) return 0L;
        return Math.max(0L, profile.taskCooldowns.getOrDefault(key, 0L));
    }

    private static void writeTick(NpcProfile profile, String key, long tick) {
        if (profile.taskCooldowns == null) profile.taskCooldowns = new java.util.HashMap<>();
        if (tick <= 0L) profile.taskCooldowns.remove(key);
        else profile.taskCooldowns.put(key, tick);
    }

    public static boolean clearCombatSchedule(NpcProfile profile) {
        return clearSchedule(profile);
    }

    private static boolean clearSchedule(NpcProfile profile) {
        if (profile.taskCooldowns == null) return false;
        boolean changed = profile.taskCooldowns.remove(BLOCK_UNTIL) != null;
        return profile.taskCooldowns.remove(COUNTER_UNTIL) != null || changed;
    }

    private static boolean equipIfAvailable(ServerLevel level, SmartPlayerEntity npc,
                                             NpcProfile profile) {
        ItemStack offhand = npc.getOffhandItem();
        if (offhand.is(Items.SHIELD)) {
            npc.setDropChance(EquipmentSlot.OFFHAND, 0.0F);
            if (profile.structureSites != null) profile.structureSites.put(EQUIPPED_MARKER, "true");
            return false;
        }
        if (!offhand.isEmpty()) return false;

        if (profile.richInventory != null) {
            for (NpcStoredStack stored : profile.richInventory) {
                if (stored == null || !stored.isValid()
                        || !"minecraft:shield".equals(stored.itemId)) continue;
                ItemStack stack = stored.toItemStack(level.registryAccess());
                if (stack.isEmpty() || !stack.is(Items.SHIELD)
                        || stack.getDamageValue() >= stack.getMaxDamage()) continue;
                npc.setItemSlot(EquipmentSlot.OFFHAND, stack.copyWithCount(1));
                npc.setDropChance(EquipmentSlot.OFFHAND, 0.0F);
                profile.structureSites.put(EQUIPPED_MARKER, "true");
                return true;
            }
        }

        // Older saves may contain an ID-only shield count rather than a rich stack.
        if (profile.countItem("minecraft:shield") > 0
                && profile.takeItem("minecraft:shield", 1)) {
            ItemStack stack = new ItemStack(Items.SHIELD);
            if (profile.addStack(stack, level.registryAccess()) == 1) {
                npc.setItemSlot(EquipmentSlot.OFFHAND, stack.copy());
                npc.setDropChance(EquipmentSlot.OFFHAND, 0.0F);
                profile.structureSites.put(EQUIPPED_MARKER, "true");
                return true;
            }
        }
        return false;
    }

    private static boolean syncInventory(SmartPlayerEntity npc, NpcProfile profile,
                                         ServerLevel level) {
        if (profile.structureSites == null
                || !"true".equals(profile.structureSites.get(EQUIPPED_MARKER))) return false;

        ItemStack held = npc.getOffhandItem();
        int index = findStoredShield(profile);
        if (!held.is(Items.SHIELD)) {
            if (index >= 0 && profile.richInventory != null) {
                profile.richInventory.remove(index);
            } else {
                profile.takeItem("minecraft:shield", 1);
            }
            profile.structureSites.remove(EQUIPPED_MARKER);
            return true;
        }
        if (index < 0) {
            String encoded = NpcStoredStack.encodeSingle(held, level.registryAccess());
            if (encoded.isBlank()) return false;
            if (profile.richInventory == null) profile.richInventory = new java.util.ArrayList<>();
            profile.richInventory.add(new NpcStoredStack("minecraft:shield", 1, encoded,
                    held.getDamageValue()));
            return true;
        }

        NpcStoredStack stored = profile.richInventory.get(index);
        String encoded = NpcStoredStack.encodeSingle(held, level.registryAccess());
        if (encoded.isBlank()) return false;
        if (stored.damage == held.getDamageValue() && encoded.equals(stored.stackData)) return false;
        stored.damage = held.getDamageValue();
        stored.stackData = encoded;
        return true;
    }

    private static int findStoredShield(NpcProfile profile) {
        if (profile.richInventory == null) return -1;
        for (int i = 0; i < profile.richInventory.size(); i++) {
            NpcStoredStack stored = profile.richInventory.get(i);
            if (stored != null && stored.isValid() && "minecraft:shield".equals(stored.itemId)) return i;
        }
        return -1;
    }
}
