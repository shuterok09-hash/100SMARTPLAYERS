package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcDimensionPolicyTest {
    @Test
    void onlyOverworldAndNetherAreNpcDestinations() {
        assertTrue(NpcDimensionPolicy.isSupportedDimension(NpcDimensionPolicy.OVERWORLD));
        assertTrue(NpcDimensionPolicy.isSupportedDimension(NpcDimensionPolicy.NETHER));
        assertFalse(NpcDimensionPolicy.isSupportedDimension("minecraft:the_end"));
        assertEquals(NpcDimensionPolicy.OVERWORLD,
                NpcDimensionPolicy.normalizeDimensionId("minecraft:the_end"));
        assertEquals(NpcDimensionPolicy.OVERWORLD,
                NpcDimensionPolicy.normalizeDimensionId("example:unknown"));
    }

    @Test
    void theEndRemainsOutsideNpcTravelAndMapBoundaryPolicies() {
        assertFalse(NpcDimensionPolicy.isTravelBoundaryDimension("minecraft:the_end"));
        assertTrue(NpcDimensionPolicy.isTravelBoundaryDimension(NpcDimensionPolicy.OVERWORLD));
        assertTrue(NpcDimensionPolicy.isTravelBoundaryDimension(NpcDimensionPolicy.NETHER));
        assertTrue(WorldBoundaryWalls.buildsPhysicalBoundaryWalls(NpcDimensionPolicy.OVERWORLD));
        assertFalse(WorldBoundaryWalls.buildsPhysicalBoundaryWalls(NpcDimensionPolicy.NETHER));
        assertFalse(WorldBoundaryWalls.buildsPhysicalBoundaryWalls("minecraft:the_end"));
        assertTrue(WorldBoundaryWalls.cleansHistoricalBoundaryWalls("minecraft:the_end"));
        assertTrue(WorldBoundaryWalls.cleansHistoricalBoundaryWalls(NpcDimensionPolicy.OVERWORLD));
        assertFalse(WorldBoundaryWalls.cleansHistoricalBoundaryWalls(NpcDimensionPolicy.NETHER));
        assertEquals(2_000.0D,
                WorldBoundaryWalls.worldBorderSizeForDimension(NpcDimensionPolicy.OVERWORLD));
        assertEquals(242.0D,
                WorldBoundaryWalls.worldBorderSizeForDimension(NpcDimensionPolicy.NETHER));
        assertEquals(WorldBoundaryWalls.VANILLA_END_WORLD_BORDER_SIZE,
                WorldBoundaryWalls.worldBorderSizeForDimension("minecraft:the_end"));
        assertTrue(Double.isNaN(WorldBoundaryWalls.worldBorderSizeForDimension("example:custom")));
    }

    @Test
    void netherMovementCannotLoseTheVanillaScaledReturnRoute() {
        assertEquals(-120, NpcDimensionPolicy.clampCoordinate(NpcDimensionPolicy.NETHER, -10_000));
        assertEquals(120, NpcDimensionPolicy.clampCoordinate(NpcDimensionPolicy.NETHER, 10_000));
        assertTrue(NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, -120, 120));
        assertFalse(NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, 121, 0));
        assertEquals(-960, NpcDimensionPolicy.netherToOverworld(-120));
        assertEquals(960, NpcDimensionPolicy.netherToOverworld(120));
    }

    @Test
    void overworldPortalsAreRestrictedToCoordinatesThatScaleBackInsideTheMap() {
        assertTrue(NpcDimensionPolicy.safePortalFramePosition(
                NpcDimensionPolicy.OVERWORLD, -956, 956));
        assertFalse(NpcDimensionPolicy.safePortalFramePosition(
                NpcDimensionPolicy.OVERWORLD, -957, 0));
        assertTrue(NpcDimensionPolicy.safePortalFramePosition(
                NpcDimensionPolicy.NETHER, 116, -116));
        assertFalse(NpcDimensionPolicy.safePortalFramePosition(
                NpcDimensionPolicy.NETHER, 117, 0));
        assertTrue(NpcDimensionPolicy.safePortalFramePosition(
                NpcDimensionPolicy.NETHER, 116, 0));
        assertEquals(-120, NpcDimensionPolicy.overworldToNether(-960));
        assertEquals(120, NpcDimensionPolicy.overworldToNether(960));
    }

    @Test
    void overworldKeepsTheOriginalAsymmetricBlockBoundary() {
        assertEquals(-999, NpcDimensionPolicy.clampCoordinate(
                NpcDimensionPolicy.OVERWORLD, -10_000));
        assertEquals(998, NpcDimensionPolicy.clampCoordinate(
                NpcDimensionPolicy.OVERWORLD, 10_000));
    }
}
