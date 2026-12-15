package dev.shuterok.smartplayers.sim;

import net.minecraft.util.RandomSource;

/**
 * Seed-derived biome resource hints for virtual NPC activity.
 * This is only used while the NPC's chunk is unloaded; loaded chunks always use real blocks and drops.
 */
public final class NpcBiomeResources {
    private NpcBiomeResources() {
    }

    private static String path(String biomeId) {
        if (biomeId == null || biomeId.isBlank()) return "plains";
        int separator = biomeId.indexOf(':');
        return (separator >= 0 ? biomeId.substring(separator + 1) : biomeId).toLowerCase(java.util.Locale.ROOT);
    }

    public static String sugarCaneForBiome(String biomeId) {
        String biome = path(biomeId);
        return biome.contains("river") || biome.contains("swamp") || biome.contains("jungle")
                || biome.contains("desert") || biome.contains("beach") || biome.contains("ocean")
                ? "minecraft:sugar_cane" : "";
    }

    public static boolean hasLeatherSourceForBiome(String biomeId) {
        String biome = path(biomeId);
        return biome.contains("plains") || biome.contains("forest") || biome.contains("meadow")
                || biome.contains("savanna") || biome.contains("jungle")
                || biome.contains("swamp") || biome.contains("taiga");
    }

    public static String logForBiome(String biomeId) {
        String biome = path(biomeId);
        if (biome.contains("mangrove")) return "minecraft:mangrove_log";
        if (biome.contains("cherry")) return "minecraft:cherry_log";
        if (biome.contains("birch")) return "minecraft:birch_log";
        if (biome.contains("dark_forest")) return "minecraft:dark_oak_log";
        if (biome.contains("jungle")) return "minecraft:jungle_log";
        if (biome.contains("savanna")) return "minecraft:acacia_log";
        if (biome.contains("wooded_badlands")) return "minecraft:oak_log";
        if (biome.equals("snowy_plains") || biome.equals("snowy_beach")
                || biome.contains("frozen_ocean")) return "";
        if (biome.contains("taiga") || biome.equals("grove") || biome.contains("snowy_slopes")
                || biome.contains("jagged_peaks") || biome.contains("frozen_peaks")) {
            return "minecraft:spruce_log";
        }
        if (biome.contains("forest") || biome.equals("plains") || biome.equals("sunflower_plains")
                || biome.contains("meadow") || biome.equals("swamp") || biome.equals("river")
                || biome.equals("beach")) {
            return "minecraft:oak_log";
        }
        if (biome.equals("windswept_hills") || biome.equals("windswept_gravelly_hills")
                || biome.equals("windswept_forest")) return "minecraft:oak_log";
        return "";
    }

    public static String forageFoodForBiome(String biomeId, RandomSource random) {
        String biome = path(biomeId);
        if (biome.contains("taiga") || biome.equals("grove") || biome.contains("snowy")) {
            return random.nextInt(3) == 0 ? "minecraft:sweet_berries" : "minecraft:rabbit";
        }
        if (biome.contains("forest") || biome.contains("meadow") || biome.contains("plains")) {
            return switch (random.nextInt(4)) {
                case 0 -> "minecraft:apple";
                case 1 -> "minecraft:sweet_berries";
                case 2 -> "minecraft:carrot";
                default -> "minecraft:potato";
            };
        }
        if (biome.contains("jungle")) {
            return random.nextBoolean() ? "minecraft:melon_slice" : "minecraft:chicken";
        }
        if (biome.contains("swamp")) {
            return random.nextBoolean() ? "minecraft:sweet_berries" : "";
        }
        if (biome.contains("mushroom_fields")) return "";
        if (biome.contains("ocean") || biome.equals("river") || biome.contains("beach")) {
            return random.nextBoolean() ? "minecraft:cod" : "minecraft:salmon";
        }
        if (biome.contains("desert") || biome.contains("badlands")) {
            return "minecraft:rabbit";
        }
        return "";
    }

    /**
     * Wool source for unloaded-region simulation. Only biomes where sheep naturally
     * occur produce wool; the caller applies a gathering probability and shears wear.
     */
    public static String sheepWoolForBiome(String biomeId) {
        String biome = path(biomeId);
        if (biome.contains("plains") || biome.contains("meadow")
                || biome.contains("savanna") || biome.contains("forest")
                || biome.contains("taiga") || biome.equals("grove")
                || biome.contains("windswept") || biome.contains("snowy")) {
            return "minecraft:white_wool";
        }
        return "";
    }

    public static String meatForBiome(String biomeId, RandomSource random) {
        String biome = path(biomeId);
        if (biome.contains("ocean") || biome.equals("river")) {
            return random.nextBoolean() ? "minecraft:cod" : "minecraft:salmon";
        }
        if (biome.contains("desert") || biome.contains("badlands") || biome.contains("snowy")) {
            return random.nextBoolean() ? "minecraft:rabbit" : "minecraft:mutton";
        }
        if (biome.contains("jungle")) {
            return random.nextBoolean() ? "minecraft:chicken" : "minecraft:porkchop";
        }
        return switch (random.nextInt(4)) {
            case 0 -> "minecraft:beef";
            case 1 -> "minecraft:porkchop";
            case 2 -> "minecraft:mutton";
            default -> "minecraft:chicken";
        };
    }

    public static String fallbackResourceForBiome(String biomeId, RandomSource random) {
        String biome = path(biomeId);
        if (biome.contains("desert")) {
            return random.nextInt(3) == 0 ? "minecraft:cactus" : "minecraft:sand";
        }
        if (biome.contains("badlands")) {
            return random.nextBoolean() ? "minecraft:red_sand" : "minecraft:terracotta";
        }
        if (biome.contains("ocean") || biome.equals("river") || biome.contains("beach")) {
            return random.nextBoolean() ? "minecraft:kelp" : "minecraft:gravel";
        }
        if (biome.contains("mushroom_fields")) {
            return random.nextBoolean() ? "minecraft:red_mushroom" : "minecraft:brown_mushroom";
        }
        if (biome.contains("snowy") || biome.contains("frozen") || biome.contains("ice_spikes")) {
            return random.nextBoolean() ? "minecraft:snow_block" : "minecraft:ice";
        }
        if (biome.contains("stony_peaks") || biome.contains("stony_shore")
                || biome.contains("windswept") || biome.contains("mountain")
                || biome.contains("dripstone_caves") || biome.contains("deep_dark")
                || biome.contains("lush_caves")) {
            return random.nextBoolean() ? "minecraft:stone" : "minecraft:deepslate";
        }
        return "";
    }

    public static String oreForBiome(String biomeId, int y, RandomSource random) {
        String biome = path(biomeId);
        int roll = random.nextInt(100);
        if (biome.contains("badlands") && roll < 28) return "minecraft:raw_gold";
        if ((biome.contains("mountain") || biome.contains("peaks")) && roll < 12) {
            return "minecraft:emerald";
        }
        if (y <= 0) {
            if (roll < 34) return "minecraft:coal";
            if (roll < 58) return "minecraft:raw_iron";
            if (roll < 72) return "minecraft:raw_copper";
            if (roll < 86) return "minecraft:raw_gold";
            if (roll < 96) return "minecraft:lapis_lazuli";
            return "minecraft:diamond";
        }
        if (roll < 48) return "minecraft:coal";
        if (roll < 77) return "minecraft:raw_iron";
        if (roll < 93) return "minecraft:raw_copper";
        return "minecraft:raw_gold";
    }

    /** Capacity of one 64x64 off-screen region. Zero means the biome cannot supply the resource. */
    public static int resourceCapacity(String biomeId, String resource) {
        String biome = path(biomeId);
        return switch (resource == null ? "" : resource) {
            case "wood" -> logForBiome(biomeId).isBlank() ? 0
                    : (biome.contains("forest") || biome.contains("taiga")
                    || biome.contains("jungle") || biome.contains("wooded") ? 64 : 32);
            case "ore" -> biome.contains("badlands") || biome.contains("mountain")
                    || biome.contains("peaks") ? 36 : 20;
            case "food" -> biome.contains("desert") || biome.contains("badlands") ? 10
                    : biome.contains("ocean") || biome.equals("river") ? 20 : 32;
            case "stone" -> biome.contains("mountain") || biome.contains("peaks")
                    || biome.contains("dripstone") || biome.contains("deep_dark") ? 80 : 40;
            case "wool" -> sheepWoolForBiome(biomeId).isBlank() ? 0 : 20;
            case "farm" -> 48;
            default -> 0;
        };
    }

    /** Number of in-game ticks between gradual natural replenishment events. */
    public static long resourceRegrowthInterval(String resource) {
        return switch (resource == null ? "" : resource) {
            case "wood" -> 24_000L;
            case "ore" -> 240_000L;
            case "food" -> 6_000L;
            case "stone" -> 48_000L;
            case "wool" -> 12_000L;
            case "farm" -> 4_000L;
            default -> Long.MAX_VALUE;
        };
    }

    /** Amount returned to a depleted regional pool per regrowth interval. */
    public static int resourceRegrowthAmount(String resource) {
        return switch (resource == null ? "" : resource) {
            case "wood" -> 8;
            case "ore" -> 1;
            case "food" -> 8;
            case "stone" -> 4;
            case "wool" -> 4;
            case "farm" -> 12;
            default -> 0;
        };
    }
}
