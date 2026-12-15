package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;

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

        String threat = selectThreat(profile, random);
        int rawDamage = threatDamage(threat, random);
        boolean wins = random.nextInt(100) < victoryChance(profile, threat);
        resolveEncounter(data, profile, now, threat, rawDamage, wins);
    }

    private static String selectThreat(NpcProfile profile, RandomSource random) {
        if (profile == null || !NpcDimensionPolicy.isNether(profile.dimensionId)) {
            return switch (random.nextInt(3)) {
                case 0 -> "zombie";
                case 1 -> "skeleton";
                default -> "spider";
            };
        }
        String biome = profile.biomeId == null ? "" : profile.biomeId.toLowerCase(java.util.Locale.ROOT);
        if (biome.contains("crimson_forest")) {
            return switch (random.nextInt(4)) {
                case 0, 1 -> "hoglin";
                case 2 -> "piglin";
                default -> "zombified_piglin";
            };
        }
        if (biome.contains("soul_sand_valley")) {
            return switch (random.nextInt(4)) {
                case 0, 1 -> "ghast";
                case 2 -> "wither_skeleton";
                default -> "skeleton";
            };
        }
        if (biome.contains("basalt_deltas")) {
            return switch (random.nextInt(4)) {
                case 0, 1 -> "magma_cube";
                case 2 -> "ghast";
                default -> "blaze";
            };
        }
        if (biome.contains("warped_forest")) {
            return switch (random.nextInt(4)) {
                case 0 -> "enderman";
                case 1 -> "hoglin";
                case 2 -> "piglin";
                default -> "blaze";
            };
        }
        return switch (random.nextInt(5)) {
            case 0, 1 -> "piglin";
            case 2 -> "blaze";
            case 3 -> "ghast";
            default -> "wither_skeleton";
        };
    }

    private static int threatDamage(String threat, RandomSource random) {
        return switch (threat) {
            case "ghast", "blaze" -> 4 + random.nextInt(4);
            case "hoglin", "wither_skeleton" -> 4 + random.nextInt(3);
            case "magma_cube" -> 3 + random.nextInt(4);
            default -> 2 + random.nextInt(4);
        };
    }

    public static int victoryChance(NpcProfile profile, String threat) {
        int chance = victoryChance(profile);
        if ("ghast".equals(threat) || "blaze".equals(threat)) chance -= 16;
        else if ("hoglin".equals(threat) || "wither_skeleton".equals(threat)) chance -= 10;
        else if ("magma_cube".equals(threat)) chance -= 5;
        return Math.max(5, Math.min(85, chance));
    }

    /** Per-thousand chance during each 200-tick check; homes and watchtowers reduce exposure. */
    public static int encounterChancePerThousand(NpcProfile profile, long timeOfDay) {
        if (profile == null) return 0;
        boolean night = timeOfDay >= 13_000L && timeOfDay <= 23_000L;
        int chance = night ? 2 : 1;
        if (profile.y <= 45) chance += 2;

        String biome = profile.biomeId == null ? "" : profile.biomeId.toLowerCase(java.util.Locale.ROOT);
        if (biome.contains("dark_forest") || biome.contains("swamp") || biome.contains("badlands")) {
            chance++;
        }
        if (NpcDimensionPolicy.isNether(profile.dimensionId)) {
            chance += 2;
            if (biome.contains("soul_sand_valley") || biome.contains("basalt_deltas")) chance++;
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

    /** Applies a deterministic encounter result; exposed for regression tests. */
    public static boolean resolveEncounter(SmartPlayersSavedData data, NpcProfile profile, long now,
                                            String threat, int rawDamage, boolean npcWins) {
        if (data == null || profile == null || !profile.alive) return false;
        String attacker = threat == null || threat.isBlank() ? "hostile mob" : threat;

        if (npcWins) {
            profile.kills++;
            if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
                NpcToolCrafting.damageTool(profile);
            }
            if ("zombie".equals(attacker) && profile.canAddItem("minecraft:rotten_flesh", 1)) {
                profile.addItem("minecraft:rotten_flesh", 1);
            }
            grantVirtualNetherLoot(profile, attacker, now);
            profile.lastAction = "defended against a " + attacker + " while off-screen";
            data.changed();
            return true;
        }

        int damage = Math.max(1, rawDamage);
        double protection = NpcArmorCrafting.effectiveArmorPoints(profile, damage);
        damage = Math.max(1, (int) Math.ceil(damage * (1.0D - protection / 25.0D)));
        if (profile.hunger <= 20) damage++;
        profile.health = Math.max(0, profile.health - damage);
        NpcArmorCrafting.damageAllPieces(profile);
        if (profile.equippedTool != null && profile.equippedTool.endsWith("_sword")) {
            NpcToolCrafting.damageTool(profile);
        }
        profile.lastAction = "wounded by a " + attacker + " while off-screen";
        if (profile.health == 0) {
            data.markNpcDead(profile.uuid, "hostile encounter with " + attacker, now);
            profile.lastAction = "killed by a " + attacker;
        }
        data.changed();
        return false;
    }

    private static void grantVirtualNetherLoot(NpcProfile profile, String threat, long now) {
        if (profile == null || !NpcDimensionPolicy.isNether(profile.dimensionId)) return;
        RandomSource random = RandomSource.create(profile.uuid.hashCode() ^ now ^ threat.hashCode());
        switch (threat) {
            case "blaze" -> {
                if (random.nextInt(2) == 0) addLoot(profile, "minecraft:blaze_rod", 1);
            }
            case "ghast" -> {
                addLoot(profile, "minecraft:gunpowder", 1 + random.nextInt(2));
                if (random.nextInt(3) == 0) addLoot(profile, "minecraft:ghast_tear", 1);
            }
            case "hoglin" -> {
                addLoot(profile, "minecraft:porkchop", 1 + random.nextInt(3));
                if (random.nextInt(4) == 0) addLoot(profile, "minecraft:leather", 1);
            }
            case "piglin", "zombified_piglin" ->
                    addLoot(profile, "minecraft:gold_nugget", 1 + random.nextInt(2));
            case "wither_skeleton" -> addLoot(profile, "minecraft:coal", 1 + random.nextInt(2));
            case "magma_cube" -> addLoot(profile, "minecraft:magma_cream", 1);
            case "enderman" -> {
                if (random.nextInt(3) == 0) addLoot(profile, "minecraft:ender_pearl", 1);
            }
            default -> {
            }
        }
    }

    private static void addLoot(NpcProfile profile, String itemId, int amount) {
        if (amount > 0 && profile.canAddItem(itemId, amount)) profile.addItem(itemId, amount);
    }
}
