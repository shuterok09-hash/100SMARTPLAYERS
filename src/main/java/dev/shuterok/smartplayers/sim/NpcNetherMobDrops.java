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
            default -> { }
        }
        return Map.copyOf(drops);
    }

    /** Vanilla blaze-rod uniform-bonus distribution for Looting 0–III. */
    public static int blazeRodsForRoll(int lootingLevel, float roll) {
        int looting = Math.max(0, Math.min(3, lootingLevel));
        float value = Math.max(0.0F, Math.min(0.99999994F, roll));
        return switch (looting) {
            case 0 -> value < 0.5F ? 1 : 0;
            case 1 -> value < 0.25F ? 0 : value < 0.75F ? 1 : 2;
            case 2 -> value < 0.125F ? 0 : value < 0.5F ? 1 : value < 0.875F ? 2 : 3;
            default -> value < (1.0F / 12.0F) ? 0
                    : value < (1.0F / 3.0F) ? 1
                    : value < (2.0F / 3.0F) ? 2
                    : value < (11.0F / 12.0F) ? 3 : 4;
        };
    }

    /** Vanilla 2.5% rare-player-drop chance plus one percentage point per Looting level. */
    public static float rareDropChance(int lootingLevel) {
        return 0.025F + Math.max(0, Math.min(3, lootingLevel)) * 0.01F;
    }
}
