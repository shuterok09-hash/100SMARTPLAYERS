package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import dev.shuterok.smartplayers.sim.NpcToolCrafting;
import dev.shuterok.smartplayers.sim.NpcArmorCrafting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import net.minecraft.util.RandomSource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class NpcCombatSimulator {
    private NpcCombatSimulator() {
    }

    public static void tick(ServerLevel level, SmartPlayersSavedData data, long tick) {
        if (tick % 40L != 0L) return;
        List<NpcProfile> profiles = new ArrayList<>(data.profiles.values());
        if (profiles.size() < 2) return;

        String currentDimension = level.dimension().identifier().toString();
        RandomSource random = RandomSource.create(level.getSeed() ^ tick ^ 0xB4771EL);
        for (int i = 0; i < profiles.size(); i++) {
            NpcProfile first = profiles.get(i);
            if (!first.alive
                    || !NpcDimensionPolicy.sameDimension(first.dimensionId, currentDimension)
                    || isMaterialized(level, data, first)) continue;
            for (int j = i + 1; j < profiles.size(); j++) {
                NpcProfile second = profiles.get(j);
                if (!second.alive
                        || !NpcDimensionPolicy.sameDimension(second.dimensionId, currentDimension)
                        || isMaterialized(level, data, second)) continue;
                if (!data.areHostile(first, second)) continue;
                if (distanceSquared(first, second) > 24L * 24L) continue;
                if (random.nextInt(100) >= 18) continue;

                NpcProfile attacker = random.nextBoolean() ? first : second;
                NpcProfile victim = attacker == first ? second : first;
                int rawDamage = 2 + random.nextInt(4)
                        + weaponEnchantmentBonus(attacker, level);
                double effectiveArmor = NpcArmorCrafting.effectiveArmorPoints(victim, rawDamage);
                int damage = Math.max(1, (int) Math.ceil(rawDamage * (1.0D - effectiveArmor / 25.0D)));
                int protection = NpcArmorCrafting.protectionEnchantmentPoints(victim, level, "generic");
                damage = Math.max(1, (int) Math.ceil(damage * (1.0D - protection * 0.04D)));
                victim.health = Math.max(0, victim.health - damage);
                NpcArmorCrafting.damageAllPieces(victim, level);
                if (attacker.equippedTool != null && attacker.equippedTool.endsWith("_sword")) {
                    NpcToolCrafting.damageTool(attacker, level);
                }
                attacker.lastAction = "fighting " + victim.name;
                victim.lastAction = "under attack by " + attacker.name;
                if (victim.health == 0) {
                    String attackerClanId = attacker.clanId;
                    String victimClanId = victim.clanId;
                    data.markNpcDead(victim.uuid, "combat with " + attacker.name, tick);
                    attacker.kills++;
                    NpcExperienceProgression.grant(attacker, 12);
                    attacker.coins = SmartPlayersSavedData.saturatingAdd(
                            attacker.coins, 15L, Long.MAX_VALUE / 2L);
                    attacker.lastAction = "defeated " + victim.name;
                    data.adjustRelationship(attacker.uuid, victim.uuid, -100);
                    if (!attackerClanId.isBlank() && !victimClanId.isBlank()
                            && !attackerClanId.equals(victimClanId)) {
                        data.setClanRelation(attackerClanId, victimClanId,
                                data.clanRelation(attackerClanId, victimClanId) - 25);
                    }
                }
                data.changed();
                break;
            }
        }
    }

    private static int weaponEnchantmentBonus(NpcProfile profile, ServerLevel level) {
        if (profile == null || level == null || profile.equippedTool == null
                || profile.equippedTool.isBlank()) return 0;
        try {
            var stack = new NpcStoredStack(profile.equippedTool, 1,
                    profile.equippedToolData, profile.equippedToolDamage)
                    .toItemStack(level.registryAccess());
            if (stack.isEmpty()) return 0;
            var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            var enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack);
            Holder<Enchantment> sharpness = registry.getOrThrow(Enchantments.SHARPNESS);
            return enchantments.getLevel(sharpness);
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static boolean isMaterialized(ServerLevel level, SmartPlayersSavedData data, NpcProfile profile) {
        try {
            return level.getEntity(UUID.fromString(profile.uuid)) != null;
        } catch (IllegalArgumentException exception) {
            data.markNpcDead(profile.uuid, "invalid UUID");
            return true;
        }
    }

    private static long distanceSquared(NpcProfile first, NpcProfile second) {
        long dx = (long) first.x - second.x;
        long dz = (long) first.z - second.z;
        return dx * dx + dz * dz;
    }
}
