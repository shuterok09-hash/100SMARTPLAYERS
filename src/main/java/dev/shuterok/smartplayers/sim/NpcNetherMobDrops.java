package dev.shuterok.smartplayers.sim;

import net.minecraft.util.RandomSource;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Rolls the vanilla player/tamed-wolf-only Nether loot tables for Smart Players.
 * SmartPlayerEntity is a Mob rather than a Player, so vanilla's killed_by_player
 * loot condition deliberately omits these entries. The distribution and Looting
 * adjustments below mirror the Java Edition loot tables without creating fixed loot.
 */
public final class NpcNetherMobDrops {
    private NpcNetherMobDrops() {
    }

    public static Map<String, Integer> rollPlayerOnlyDrops(String entityPath,
                                                            int lootingLevel,
                                                            RandomSource random) {
        if (entityPath == null || random == null) return Map.of();
        int looting = Math.max(0, Math.min(3, lootingLevel));
        Map<String, Integer> drops = new LinkedHashMap<>();
        switch (entityPath) {
            case "blaze" -> {
                int rods = blazeRodsForRoll(looting, random.nextFloat());
                if (rods > 0) drops.put("minecraft:blaze_rod", rods);
            }
            case "wither_skeleton" -> {
                if (random.nextFloat() < rareDropChance(looting)) {
                    drops.put("minecraft:wither_skeleton_skull", 1);
                }
            }
            case "zombified_piglin" -> {
                if (random.nextFloat() < rareDropChance(looting)) {
                    drops.put("minecraft:gold_ingot", 1);
                }
            }
            case "hoglin" -> {
                // Hoglin leather is gated by killed_by_player in the vanilla loot table.
                int leather = random.nextInt(2) + random.nextInt(looting + 1);
                if (leather > 0) drops.put("minecraft:leather", leather);
            }
            default -> { }
        }
        return Map.copyOf(drops);
    }

    /** Ordinary vanilla mob drops for off-screen encounters, plus player-only table rolls. */
    public static Map<String, Integer> rollVirtualDrops(String entityPath,
                                                         int lootingLevel,
                                                         RandomSource random) {
        if (entityPath == null || random == null) return Map.of();
        Map<String, Integer> drops = new LinkedHashMap<>();
        switch (entityPath) {
            case "hoglin" -> drops.put("minecraft:raw_porkchop", 2 + random.nextInt(3));
            case "ghast" -> {
                if (random.nextBoolean()) drops.put("minecraft:ghast_tear", 1);
                int powder = random.nextInt(3);
                if (powder > 0) drops.put("minecraft:gunpowder", powder);
            }
            case "wither_skeleton" -> {
                int bones = random.nextInt(3);
                if (bones > 0) drops.put("minecraft:bone", bones);
                if (random.nextInt(3) == 0) drops.put("minecraft:coal", 1);
            }
            case "magma_cube" -> {
                if (random.nextBoolean()) drops.put("minecraft:magma_cream", 1 + random.nextInt(2));
            }
            case "zombified_piglin" -> {
                if (random.nextBoolean()) drops.put("minecraft:rotten_flesh", 1);
                if (random.nextBoolean()) drops.put("minecraft:gold_nugget", 1);
            }
            case "zombie" -> drops.put("minecraft:rotten_flesh", 1);
            case "skeleton" -> {
                drops.put("minecraft:bone", 1);
                drops.put("minecraft:arrow", 1);
            }
            case "spider" -> {
                drops.put("minecraft:string", 1);
                if (random.nextInt(3) == 0) drops.put("minecraft:spider_eye", 1);
            }
            default -> { }
        }
        rollPlayerOnlyDrops(entityPath, lootingLevel, random).forEach(
                (id, count) -> drops.merge(id, count, Integer::sum));
        return Map.copyOf(drops);
    }

    /** Vanilla blaze-rod uniform-bonus distribution for Looting 0–III. */
    public static int blazeRodsForRoll(int lootingLevel, float roll) {
        int looting = Math.max(0, Math.min(3, lootingLevel));
        float value = Math.max(0.0F, Math.min(0.99999994F, roll));
        int bonusOutcomes = looting + 1;
        int outcome = Math.min(2 * bonusOutcomes - 1,
                (int) (value * 2 * bonusOutcomes));
        int baseDrop = outcome / bonusOutcomes;
        int lootingBonus = outcome % bonusOutcomes;
        return baseDrop + lootingBonus;
    }

    /** Vanilla 2.5% rare-player-drop chance plus one percentage point per Looting level. */
    public static float rareDropChance(int lootingLevel) {
        return 0.025F + Math.max(0, Math.min(3, lootingLevel)) * 0.01F;
    }
}
