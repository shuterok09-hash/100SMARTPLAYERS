package dev.shuterok.smartplayers.economy;

/** Economy rewards for mining natural resources and blocks. */
public final class MiningRewards {
    private MiningRewards() {
    }

    public static boolean isRewardable(String blockId) {
        return coinsForBlock(blockId) > 0L;
    }

    public static long coinsForBlock(String blockId) {
        if (blockId == null || blockId.isBlank()) return 0L;
        int separator = blockId.indexOf(':');
        String path = separator >= 0 ? blockId.substring(separator + 1) : blockId;

        if (path.equals("ancient_debris")) return 30L;
        if (path.endsWith("_ore")) {
            if (path.contains("diamond")) return 20L;
            if (path.contains("emerald")) return 18L;
            if (path.contains("gold")) return 8L;
            if (path.contains("iron")) return 5L;
            if (path.contains("lapis") || path.contains("redstone")) return 4L;
            if (path.contains("quartz")) return 3L;
            if (path.contains("copper") || path.contains("coal")) return 2L;
            return 1L;
        }

        if (path.endsWith("_log") || path.endsWith("_stem") || path.endsWith("_hyphae")) return 1L;
        return switch (path) {
            case "stone", "cobblestone", "deepslate", "cobbled_deepslate",
                    "granite", "diorite", "andesite", "tuff", "calcite",
                    "netherrack", "blackstone", "basalt", "smooth_basalt",
                    "end_stone", "sandstone", "red_sandstone", "gravel", "clay" -> 1L;
            case "obsidian", "crying_obsidian" -> 5L;
            default -> 0L;
        };
    }
}
