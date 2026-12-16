package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcHouseArchitectureTest {
    @Test
    void biomeFamiliesSelectDistinctSilhouettesAndPalettes() {
        assertStyle("minecraft:plains", "temperate_cottage", NpcHouseArchitecture.Roof.GABLE);
        assertStyle("minecraft:old_growth_pine_taiga", "taiga_chalet", NpcHouseArchitecture.Roof.GABLE);
        assertStyle("minecraft:desert", "desert_compound", NpcHouseArchitecture.Roof.FLAT_PARAPET);
        assertStyle("minecraft:eroded_badlands", "badlands_pueblo", NpcHouseArchitecture.Roof.FLAT_PARAPET);
        assertStyle("minecraft:savanna_plateau", "savanna_lodge", NpcHouseArchitecture.Roof.FLAT_PARAPET);
        assertStyle("minecraft:jungle", "jungle_canopy", NpcHouseArchitecture.Roof.GABLE);
        assertStyle("minecraft:mangrove_swamp", "mangrove_marsh", NpcHouseArchitecture.Roof.GABLE);
        assertStyle("minecraft:cherry_grove", "cherry_grove", NpcHouseArchitecture.Roof.GABLE);
        assertStyle("minecraft:stony_shore", "coastal_house", NpcHouseArchitecture.Roof.GABLE);
        assertStyle("minecraft:mushroom_fields", "mushroom_house", NpcHouseArchitecture.Roof.FLAT_PARAPET);
        assertStyle("minecraft:basalt_deltas", "nether_keep", NpcHouseArchitecture.Roof.FLAT_PARAPET);
        assertStyle("minecraft:the_end", "end_residence", NpcHouseArchitecture.Roof.FLAT_PARAPET);
    }

    @Test
    void persistedStyleIdsResolveExactlyAndUnknownIdsFailSafely() {
        assertEquals("desert_compound", NpcHouseArchitecture.byId("desert_compound").id());
        assertEquals("minecraft:sandstone",
                NpcHouseArchitecture.byId("desert_compound").roofBlock());
        assertEquals("temperate_cottage", NpcHouseArchitecture.byId("future_style").id());
        assertEquals("temperate_cottage", NpcHouseArchitecture.forBiome(null).id());
    }

    @Test
    void biomeFamiliesUseDistinctRoofAndAccentMaterials() {
        var desert = NpcHouseArchitecture.forBiome("minecraft:desert");
        var taiga = NpcHouseArchitecture.forBiome("minecraft:taiga");
        var jungle = NpcHouseArchitecture.forBiome("minecraft:jungle");
        var cherry = NpcHouseArchitecture.forBiome("minecraft:cherry_grove");
        var end = NpcHouseArchitecture.forBiome("minecraft:the_end");

        assertNotEquals(desert.roofBlock(), taiga.roofBlock());
        assertNotEquals(desert.accentBlock(), jungle.accentBlock());
        assertNotEquals(cherry.windowPane(), taiga.windowPane());
        assertEquals("minecraft:purpur_block", end.roofBlock());
    }

    private static void assertStyle(String biome, String expectedId, NpcHouseArchitecture.Roof roof) {
        var style = NpcHouseArchitecture.forBiome(biome);
        assertEquals(expectedId, style.id(), biome);
        assertEquals(roof, style.roof(), biome);
        assertFalse(style.accentBlock().isBlank(), biome + " must have an accent palette");
        assertFalse(style.windowPane().isBlank(), biome + " must define a window palette");
    }
}
