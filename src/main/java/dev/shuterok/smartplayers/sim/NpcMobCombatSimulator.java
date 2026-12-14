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

        long timeOfDay = Math.floorMod(level.getLevelData().getDayTime(), 24_000L);
        int chance = encounterChancePerThousand(profile, timeOfDay);
        if (chance <= 0) return;

        RandomSource random = RandomSource.create(
                level.getSeed() ^ profile.uuid.hashCode() ^ now ^ RANDOM_SALT);
        if (random.nextInt(1_000) >= chance) return;

        String threat = switch (random.nextInt(3)) {
            case 0 -> "zombie";
            case 1 -> "skeleton";
            default -> "spider";
        };
        int rawDamage = 2 + random.nextInt(4);
        boolean wins = random.nextInt(100) < victoryChance(profile);
        resolveEncounter(data, profile, now, threat, rawDamage, wins);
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
}
