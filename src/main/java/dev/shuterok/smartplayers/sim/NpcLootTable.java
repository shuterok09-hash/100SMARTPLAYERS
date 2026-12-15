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
        if (blockId == null || blockId.isBlank() || random == null) return Map.of();
        String path = blockId.substring(blockId.indexOf(':') + 1);

        if ("ancient_debris".equals(path)) return Map.of("minecraft:ancient_debris", 1);
        // Mining ordinary stone without Silk Touch yields cobblestone, not stone.
        if ("stone".equals(path)) return Map.of("minecraft:cobblestone", 1);
        if ("gravel".equals(path)) {
            return random.nextFloat() < 0.10F
                    ? Map.of("minecraft:flint", 1) : Map.of("minecraft:gravel", 1);
        }
        if ("glowstone".equals(path)) return Map.of("minecraft:glowstone_dust", 2 + random.nextInt(3));
        if (!path.endsWith("_ore")) return Map.of(blockId, 1);

        if (path.contains("coal")) return Map.of("minecraft:coal", 1 + random.nextInt(2));
        if (path.contains("diamond")) return Map.of("minecraft:diamond", 1);
        if (path.contains("emerald")) return Map.of("minecraft:emerald", 1);
        if (path.contains("iron")) return Map.of("minecraft:raw_iron", 1);
        if (path.contains("copper")) return Map.of("minecraft:raw_copper", 2 + random.nextInt(4));
        if (path.contains("gold") && path.startsWith("nether")) {
            return Map.of("minecraft:gold_nugget", 2 + random.nextInt(5));
        }
        if (path.contains("gold")) return Map.of("minecraft:raw_gold", 1);
        if (path.contains("lapis")) return Map.of("minecraft:lapis_lazuli", 4 + random.nextInt(6));
        if (path.contains("redstone")) return Map.of("minecraft:redstone", 4 + random.nextInt(2));
        if (path.contains("quartz")) return Map.of("minecraft:quartz", 1);
        return Map.of(blockId, 1);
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
