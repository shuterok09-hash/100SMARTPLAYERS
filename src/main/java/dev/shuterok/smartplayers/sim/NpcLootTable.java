package dev.shuterok.smartplayers.sim;

import net.minecraft.util.RandomSource;

import java.util.Map;

/**
 * Survival drops used by off-screen and live NPC miners.
 * This intentionally follows the normal non-Silk-Touch resource drops.
 */
public final class NpcLootTable {
    private NpcLootTable() {
    }

    public static Map<String, Integer> dropsForBlock(String blockId, RandomSource random) {
        return dropsForBlock(blockId, random, 0, false);
    }

    /**
     * Applies the real Fortune/Silk Touch intent to the block's vanilla resource family.
     * The caller still consumes a physical block and uses only actual Minecraft item IDs.
     */
    public static Map<String, Integer> dropsForBlock(String blockId, RandomSource random,
                                                     int fortuneLevel, boolean silkTouch) {
        if (blockId == null || blockId.isBlank() || random == null) return Map.of();
        String path = blockId.substring(blockId.indexOf(':') + 1);
        int fortune = Math.max(0, Math.min(3, fortuneLevel));

        if (silkTouch && (path.endsWith("_ore") || "glowstone".equals(path)
                || "gravel".equals(path) || "ancient_debris".equals(path))) {
            return Map.of(blockId, 1);
        }
        if ("gravel".equals(path)) {
            return random.nextFloat() < 0.10F + fortune * 0.10F
                    ? Map.of("minecraft:flint", 1) : Map.of("minecraft:gravel", 1);
        }
        if ("glowstone".equals(path)) {
            return Map.of("minecraft:glowstone_dust",
                    (2 + random.nextInt(3)) * fortuneMultiplier(fortune, random));
        }
        if (!path.endsWith("_ore")) return Map.of(blockId, 1);

        if (path.contains("coal") || path.contains("diamond") || path.contains("emerald")
                || path.contains("quartz")) {
            String item = path.contains("coal") ? "minecraft:coal"
                    : path.contains("diamond") ? "minecraft:diamond"
                    : path.contains("emerald") ? "minecraft:emerald" : "minecraft:quartz";
            return Map.of(item, fortuneMultiplier(fortune, random));
        }
        if (path.contains("iron")) {
            return Map.of("minecraft:raw_iron", fortuneMultiplier(fortune, random));
        }
        if (path.contains("copper")) {
            return Map.of("minecraft:raw_copper",
                    (2 + random.nextInt(4)) * fortuneMultiplier(fortune, random));
        }
        if (path.contains("gold") && path.startsWith("nether")) {
            return Map.of("minecraft:gold_nugget",
                    (2 + random.nextInt(5)) * fortuneMultiplier(fortune, random));
        }
        if (path.contains("gold")) {
            return Map.of("minecraft:raw_gold", fortuneMultiplier(fortune, random));
        }
        if (path.contains("lapis")) {
            return Map.of("minecraft:lapis_lazuli",
                    (4 + random.nextInt(6)) * fortuneMultiplier(fortune, random));
        }
        if (path.contains("redstone")) {
            return Map.of("minecraft:redstone",
                    (4 + random.nextInt(2)) * fortuneMultiplier(fortune, random));
        }
        return Map.of(blockId, 1);
    }

    private static int fortuneMultiplier(int fortune, RandomSource random) {
        return fortune <= 0 ? 1 : 1 + random.nextInt(fortune + 1);
    }

    public static long coinReward(String blockId) {
        if (blockId == null) return 0L;
        String path = blockId.substring(blockId.indexOf(':') + 1);
        if (path.contains("ancient_debris")) return 30L;
        if (!path.endsWith("_ore")) return 1L;
        if (path.contains("diamond")) return 20L;
        if (path.contains("emerald")) return 18L;
        if (path.contains("gold")) return 8L;
        if (path.contains("iron")) return 5L;
        if (path.contains("lapis") || path.contains("redstone")) return 4L;
        if (path.contains("copper") || path.contains("coal")) return 2L;
        return 1L;
    }
}
