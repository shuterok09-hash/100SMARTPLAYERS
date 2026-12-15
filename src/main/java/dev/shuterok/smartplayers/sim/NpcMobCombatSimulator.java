package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.NpcStoredStack;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;

import java.util.Map;

/** Abstract hostile-mob encounters for NPCs simulated outside the active entity radius. */
public final class NpcMobCombatSimulator {
    public static final long ENCOUNTER_CHECK_INTERVAL = 200L;
    private static final long RANDOM_SALT = 0x6A09E667F3BCC909L;

    private NpcMobCombatSimulator() {
    }

    public static void tick(ServerLevel level, SmartPlayersSavedData data,
                            NpcProfile profile, long now) {
        if (level == null || data == null || profile == null || !profile.alive
                || now < profile.lastThreatTick
                || now - profile.lastThreatTick < ENCOUNTER_CHECK_INTERVAL) return;
        profile.lastThreatTick = now;

        long timeOfDay = Math.floorMod(level.getGameTime(), 24_000L);
        int chance = encounterChancePerThousand(profile, timeOfDay);
        if (chance <= 0) return;

        RandomSource random = RandomSource.create(
                level.getSeed() ^ profile.uuid.hashCode() ^ now ^ RANDOM_SALT);
        if (random.nextInt(1_000) >= chance) return;

        boolean nether = NpcDimensionPolicy.isNether(profile.dimensionId);
        String threat = nether ? switch (random.nextInt(6)) {
            case 0 -> "blaze";
            case 1 -> "ghast";
            case 2 -> "hoglin";
            case 3 -> "wither_skeleton";
            case 4 -> "magma_cube";
            default -> "zombified_piglin";
        } : switch (random.nextInt(3)) {
            case 0 -> "zombie";
            case 1 -> "skeleton";
            default -> "spider";
        };
        int rawDamage = switch (threat) {
            case "ghast", "hoglin", "wither_skeleton" -> 4 + random.nextInt(4);
            case "blaze" -> 3 + random.nextInt(4);
            case "magma_cube" -> 2 + random.nextInt(4);
            default -> 2 + random.nextInt(4);
        };
        int combatChance = victoryChance(profile) + combatEnchantmentBonus(level, profile, threat);
        if ("blaze".equals(threat) || "ghast".equals(threat)) combatChance -= 8;
        if ("hoglin".equals(threat) && profile.health >= 16) combatChance += 4;
        boolean wins = random.nextInt(100) < Math.max(5, Math.min(85, combatChance));
        resolveEncounter(data, profile, now, threat, rawDamage, wins,
                random, lootingLevel(level, profile), level);
    }

    /** Per-thousand chance during each 200-tick check; homes and watchtowers reduce exposure. */
    public static int encounterChancePerThousand(NpcProfile profile, long timeOfDay) {
        if (profile == null) return 0;
        boolean nether = NpcDimensionPolicy.isNether(profile.dimensionId);
        boolean night = !nether && timeOfDay >= 13_000L && timeOfDay <= 23_000L;
        int chance = nether ? 2 : night ? 2 : 1;
        if (profile.y <= 45) chance += 2;

        String biome = profile.biomeId == null ? "" : profile.biomeId.toLowerCase(java.util.Locale.ROOT);
        if (biome.contains("dark_forest") || biome.contains("swamp") || biome.contains("badlands")) {
            chance++;
        }
        if (nether) {
            if (biome.contains("basalt_deltas")) chance += 3;
            else if (biome.contains("soul_sand_valley")) chance += 2;
            else chance++;
        }
        if (profile.hunger <= 20) chance++;

        if (profile.homeBuilt && profile.homeFurnished && !profile.virtualHomePending) {
            long dx = (long) profile.x - profile.homeX;
            long dy = (long) profile.y - profile.homeY;
            long dz = (long) profile.z - profile.homeZ;
            if (dx * dx + dy * dy + dz * dz <= 32L * 32L) chance--;
        }
        if (NpcSettlementBuilder.hasBuiltFacility(profile, "watchtower")) chance--;
        return Math.max(0, Math.min(8, chance));
    }

    public static int victoryChance(NpcProfile profile) {
        if (profile == null) return 0;
        int weaponTier = NpcToolCrafting.tierOf(profile.equippedTool);
        double armor = NpcArmorCrafting.effectiveArmorPoints(profile, 5);
        int chance = 18 + weaponTier * 9 + (int) Math.round(armor * 2.0D);
        if ("hunter".equals(profile.profession)) chance += 5;
        if (profile.hunger <= 20) chance -= 8;
        if (profile.health <= 6) chance -= 10;
        return Math.max(8, Math.min(85, chance));
    }

    private static int combatEnchantmentBonus(ServerLevel level, NpcProfile profile, String threat) {
        if (level == null || profile == null || profile.equippedTool == null
                || profile.equippedTool.isBlank()) return 0;
        try {
            var tool = new NpcStoredStack(profile.equippedTool, 1,
                    profile.equippedToolData, profile.equippedToolDamage)
                    .toItemStack(level.registryAccess());
            if (tool.isEmpty()) return 0;
            var registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
            var enchantments = EnchantmentHelper.getEnchantmentsForCrafting(tool);
            int sharpness = enchantments.getLevel(registry.getOrThrow(Enchantments.SHARPNESS));
            int smite = enchantments.getLevel(registry.getOrThrow(Enchantments.SMITE));
            int bane = enchantments.getLevel(registry.getOrThrow(Enchantments.BANE_OF_ARTHROPODS));
            int fireAspect = enchantments.getLevel(registry.getOrThrow(Enchantments.FIRE_ASPECT));
            int bonus = sharpness * 4 + fireAspect * 2;
            if ("wither_skeleton".equals(threat) || "zombified_piglin".equals(threat)
                    || "skeleton".equals(threat) || "zombie".equals(threat)) bonus += smite * 7;
            if ("spider".equals(threat) || "cave_spider".equals(threat)) bonus += bane * 7;
            return bonus;
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static int lootingLevel(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null || profile.equippedTool == null
                || profile.equippedTool.isBlank()) return 0;
        try {
            var tool = new NpcStoredStack(profile.equippedTool, 1,
                    profile.equippedToolData, profile.equippedToolDamage)
                    .toItemStack(level.registryAccess());
            if (tool.isEmpty()) return 0;
            Holder<Enchantment> looting = level.registryAccess()
                    .lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.LOOTING);
            return Math.max(0, EnchantmentHelper.getEnchantmentsForCrafting(tool).getLevel(looting));
        } catch (RuntimeException ignored) {
            return 0;
        }
    }

    private static int vanillaExperienceReward(String threat) {
        return switch (threat == null ? "" : threat) {
            case "blaze" -> 10;
            case "ghast", "hoglin", "wither_skeleton", "zombified_piglin",
                    "zombie", "skeleton", "spider" -> 5;
            case "magma_cube" -> 4;
            default -> 0;
        };
    }


    public static boolean resolveEncounter(SmartPlayersSavedData data, NpcProfile profile, long now,
                                            String threat, int rawDamage, boolean npcWins) {
        return resolveEncounter(data, profile, now, threat, rawDamage, npcWins,
                RandomSource.create(now ^ (profile == null ? 0L : profile.uuid.hashCode())), 0, null);
    }

    private static boolean resolveEncounter(SmartPlayersSavedData data, NpcProfile profile, long now,
                                             String threat, int rawDamage, boolean npcWins,
                                             RandomSource random, int lootingLevel, ServerLevel level) {
        if (data == null || profile == null || !profile.alive || random == null) return false;
        String attacker = threat == null || threat.isBlank() ? "hostile mob" : threat;

        if (npcWins) {
            profile.kills++;
            if (profile.equippedTool != null && (profile.equippedTool.endsWith("_sword")
                    || profile.equippedTool.endsWith("_axe"))) {
                if (level != null) NpcToolCrafting.damageTool(profile, level);
                else NpcToolCrafting.damageTool(profile);
            }
            String biome = profile.biomeId == null ? "" : profile.biomeId.toLowerCase(java.util.Locale.ROOT);
            boolean nether = NpcDimensionPolicy.isNether(profile.dimensionId)
                    || biome.contains("nether") || biome.contains("basalt_deltas")
                    || biome.contains("soul_sand_valley") || biome.contains("crimson_forest")
                    || biome.contains("warped_forest");
            if (nether || "zombie".equals(attacker) || "skeleton".equals(attacker)
                    || "spider".equals(attacker)) {
                int experience = vanillaExperienceReward(attacker);
                NpcExperienceProgression.grant(profile, experience);
                Map<String, Integer> drops =
                        NpcNetherMobDrops.rollVirtualDrops(attacker, lootingLevel, random);
                for (var entry : drops.entrySet()) {
                    if (profile.canAddItem(entry.getKey(), entry.getValue())) {
                        profile.addItem(entry.getKey(), entry.getValue());
                    }
                }
            }
            profile.lastAction = "defended against a " + attacker + " while off-screen";
            data.changed();
            return true;
        }

        int damage = Math.max(1, rawDamage);
        double armor = NpcArmorCrafting.effectiveArmorPoints(profile, damage);
        damage = Math.max(1, (int) Math.ceil(damage * (1.0D - armor / 25.0D)));
        if (level != null) {
            String damageKind = switch (attacker) {
                case "blaze", "magma_cube" -> "fire";
                case "ghast" -> "blast";
                case "skeleton", "wither_skeleton", "ghast" -> "projectile";
                default -> "generic";
            };
            int enchantProtection = NpcArmorCrafting.protectionEnchantmentPoints(
                    profile, level, damageKind);
            damage = Math.max(1, (int) Math.ceil(damage
                    * (1.0D - enchantProtection * 0.04D)));
        }
        if (profile.hunger <= 20) damage++;
        profile.health = Math.max(0, profile.health - damage);
        if (level != null) NpcArmorCrafting.damageAllPieces(profile, level);
        else NpcArmorCrafting.damageAllPieces(profile);
        if (profile.equippedTool != null && (profile.equippedTool.endsWith("_sword")
                || profile.equippedTool.endsWith("_axe"))) {
            if (level != null) NpcToolCrafting.damageTool(profile, level);
            else NpcToolCrafting.damageTool(profile);
        }
        profile.lastAction = "wounded by a " + attacker + " while off-screen";
        if (profile.health == 0) {
            data.markNpcDead(profile.uuid, "hostile encounter with " + attacker, now);
            profile.lastAction = "killed by a " + attacker;
        }
        data.changed();
        return false;
    }
}
