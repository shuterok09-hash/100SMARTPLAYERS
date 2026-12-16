package dev.shuterok.smartplayers.sim;

import java.util.Locale;

/**
 * Small, deterministic architecture catalogue. The biome chooses the building's
 * silhouette and accent palette; the NPC's saved timber choice remains independent
 * so a later upgrade always matches the first house.
 */
public final class NpcHouseArchitecture {
    public enum Roof {
        GABLE,
        FLAT_PARAPET
    }

    public record Style(String id, Roof roof, String roofBlock,
                        String accentBlock, String windowPane) {}

    private static final Style TEMPERATE = new Style(
            "temperate_cottage", Roof.GABLE, "", "minecraft:stone_bricks", "minecraft:glass_pane");
    private static final Style TAIGA = new Style(
            "taiga_chalet", Roof.GABLE, "", "minecraft:mossy_cobblestone", "minecraft:light_blue_stained_glass_pane");
    private static final Style DESERT = new Style(
            "desert_compound", Roof.FLAT_PARAPET, "minecraft:sandstone", "minecraft:cut_sandstone", "minecraft:orange_stained_glass_pane");
    private static final Style BADLANDS = new Style(
            "badlands_pueblo", Roof.FLAT_PARAPET, "minecraft:red_sandstone", "minecraft:terracotta", "minecraft:red_stained_glass_pane");
    private static final Style SAVANNA = new Style(
            "savanna_lodge", Roof.FLAT_PARAPET, "", "minecraft:orange_terracotta", "minecraft:yellow_stained_glass_pane");
    private static final Style JUNGLE = new Style(
            "jungle_canopy", Roof.GABLE, "", "minecraft:mossy_cobblestone", "minecraft:lime_stained_glass_pane");
    private static final Style MANGROVE = new Style(
            "mangrove_marsh", Roof.GABLE, "", "minecraft:mud_bricks", "minecraft:cyan_stained_glass_pane");
    private static final Style CHERRY = new Style(
            "cherry_grove", Roof.GABLE, "", "minecraft:calcite", "minecraft:pink_stained_glass_pane");
    private static final Style COASTAL = new Style(
            "coastal_house", Roof.GABLE, "", "minecraft:prismarine_bricks", "minecraft:light_blue_stained_glass_pane");
    private static final Style MUSHROOM = new Style(
            "mushroom_house", Roof.FLAT_PARAPET, "minecraft:brown_mushroom_block", "minecraft:red_mushroom_block", "minecraft:purple_stained_glass_pane");
    private static final Style NETHER = new Style(
            "nether_keep", Roof.FLAT_PARAPET, "minecraft:nether_bricks", "minecraft:blackstone", "minecraft:red_stained_glass_pane");
    private static final Style END = new Style(
            "end_residence", Roof.FLAT_PARAPET, "minecraft:purpur_block", "minecraft:end_stone_bricks", "minecraft:purple_stained_glass_pane");

    private NpcHouseArchitecture() {}

    public static Style forBiome(String biomeId) {
        String biome = path(biomeId);
        if (biome.contains("desert")) return DESERT;
        if (biome.contains("badlands")) return BADLANDS;
        if (biome.contains("savanna")) return SAVANNA;
        if (biome.contains("mangrove") || biome.contains("swamp")) return MANGROVE;
        if (biome.contains("jungle") || biome.contains("bamboo_jungle")) return JUNGLE;
        if (biome.contains("cherry")) return CHERRY;
        if (biome.contains("mushroom_fields")) return MUSHROOM;
        if (biome.contains("nether") || biome.contains("crimson_forest")
                || biome.contains("warped_forest") || biome.contains("basalt_deltas")
                || biome.contains("soul_sand_valley")) return NETHER;
        if (biome.equals("the_end") || biome.startsWith("end_") || biome.contains("end_highlands")
                || biome.contains("end_midlands") || biome.contains("small_end_islands")) return END;
        if (biome.contains("ocean") || biome.equals("river") || biome.contains("beach")
                || biome.contains("stony_shore")) return COASTAL;
        if (biome.contains("taiga") || biome.equals("grove") || biome.contains("snowy")
                || biome.contains("frozen") || biome.contains("ice_spikes")
                || biome.contains("jagged_peaks") || biome.contains("stony_peaks")) return TAIGA;
        return TEMPERATE;
    }

    /** Resolves a persisted style ID. Unknown or legacy IDs safely use the classic cottage. */
    public static Style byId(String id) {
        if (id == null || id.isBlank()) return TEMPERATE;
        return switch (id) {
            case "temperate_cottage" -> TEMPERATE;
            case "taiga_chalet" -> TAIGA;
            case "desert_compound" -> DESERT;
            case "badlands_pueblo" -> BADLANDS;
            case "savanna_lodge" -> SAVANNA;
            case "jungle_canopy" -> JUNGLE;
            case "mangrove_marsh" -> MANGROVE;
            case "cherry_grove" -> CHERRY;
            case "coastal_house" -> COASTAL;
            case "mushroom_house" -> MUSHROOM;
            case "nether_keep" -> NETHER;
            case "end_residence" -> END;
            default -> TEMPERATE;
        };
    }

    private static String path(String biomeId) {
        if (biomeId == null || biomeId.isBlank()) return "plains";
        int separator = biomeId.indexOf(':');
        return (separator >= 0 ? biomeId.substring(separator + 1) : biomeId)
                .toLowerCase(Locale.ROOT);
    }
}
