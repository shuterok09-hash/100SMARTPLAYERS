package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcRoofGeometryTest {
    @Test
    void everyHouseTierHasContinuousSlopesAndClosedGableEnds() {
        int[] radii = {2, 3, 4, 5};
        int[] wallHeights = {2, 2, 3, 4};
        for (int i = 0; i < radii.length; i++) {
            assertCompleteGable(radii[i], wallHeights[i], "house tier " + (i + 1));
        }
    }

    @Test
    void everyFacilityFootprintHasContinuousSlopesAndClosedGableEnds() {
        assertCompleteGable(3, 3, "standard facility");
        assertCompleteGable(4, 3, "enchanting hall");
    }

    @Test
    void stairFullBlockSideAlwaysFacesTheRidge() {
        assertEquals(net.minecraft.core.Direction.SOUTH,
                NpcRoofGeometry.stairFacing(NpcRoofGeometry.Part.NORTH_SLOPE));
        assertEquals(net.minecraft.core.Direction.NORTH,
                NpcRoofGeometry.stairFacing(NpcRoofGeometry.Part.SOUTH_SLOPE));
        assertThrows(IllegalArgumentException.class,
                () -> NpcRoofGeometry.stairFacing(NpcRoofGeometry.Part.GABLE_WALL));
        assertThrows(IllegalArgumentException.class,
                () -> NpcRoofGeometry.stairFacing(NpcRoofGeometry.Part.RIDGE));
    }

    @Test
    void pitchedRoofHasAnUnbrokenOneBlockOverhangOnEverySide() {
        int radius = 4;
        int wallHeight = 3;
        Map<String, NpcRoofGeometry.Part> cells = new HashMap<>();
        for (NpcRoofGeometry.Cell cell : NpcRoofGeometry.gable(radius, wallHeight)) {
            assertNull(cells.put(key(cell.x(), cell.y(), cell.z()), cell.part()),
                    "gable roof contains duplicate cells");
        }

        for (int z = -radius - 1; z <= radius + 1; z++) {
            for (int x = -radius - 1; x <= radius + 1; x++) {
                int y = NpcRoofGeometry.roofY(radius, wallHeight, z);
                NpcRoofGeometry.Part expected = z == 0 ? NpcRoofGeometry.Part.RIDGE
                        : z > 0 ? NpcRoofGeometry.Part.SOUTH_SLOPE : NpcRoofGeometry.Part.NORTH_SLOPE;
                assertEquals(expected, cells.get(key(x, y, z)),
                        "eave/roof gap at x=" + x + ", z=" + z + ", y=" + y);
            }
        }
        assertEquals(wallHeight + 1, NpcRoofGeometry.roofY(radius, wallHeight, radius + 1));
        assertEquals(wallHeight + 1, NpcRoofGeometry.roofY(radius, wallHeight, -radius - 1));
    }

    @Test
    void flatRoofHasACompleteDeckAndClosedParapet() {
        for (int radius : new int[]{2, 3, 4, 5}) {
            int wallHeight = 3;
            Map<String, NpcRoofGeometry.Part> cells = new HashMap<>();
            for (NpcRoofGeometry.Cell cell : NpcRoofGeometry.flatParapet(radius, wallHeight)) {
                assertNull(cells.put(key(cell.x(), cell.y(), cell.z()), cell.part()),
                        "flat roof contains duplicate cells");
            }

            for (int x = -radius - 1; x <= radius + 1; x++) {
                for (int z = -radius - 1; z <= radius + 1; z++) {
                    assertEquals(NpcRoofGeometry.Part.FLAT_DECK,
                            cells.get(key(x, wallHeight + 1, z)),
                            "flat roof deck/eave hole at x=" + x + ", z=" + z);
                    boolean edge = Math.abs(x) == radius + 1 || Math.abs(z) == radius + 1;
                    assertEquals(edge ? NpcRoofGeometry.Part.PARAPET : null,
                            cells.get(key(x, wallHeight + 2, z)),
                            "flat roof parapet is incomplete or protrudes inside the eaves");
                }
            }
        }
    }

    @Test
    void invalidRoofDimensionsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> NpcRoofGeometry.gable(0, 2));
        assertThrows(IllegalArgumentException.class, () -> NpcRoofGeometry.gable(2, 0));
    }

    private static void assertCompleteGable(int radius, int wallHeight, String label) {
        Map<String, NpcRoofGeometry.Part> cells = new HashMap<>();
        List<NpcRoofGeometry.Cell> roof = NpcRoofGeometry.gable(radius, wallHeight);
        for (NpcRoofGeometry.Cell cell : roof) {
            String key = key(cell.x(), cell.y(), cell.z());
            assertNull(cells.put(key, cell.part()), label + " contains duplicate roof cell " + key);
        }

        // Each roof course spans every X coordinate, even at the ridge.
        for (int z = -radius; z <= radius; z++) {
            int roofY = NpcRoofGeometry.roofY(radius, wallHeight, z);
            NpcRoofGeometry.Part expected = z == 0 ? NpcRoofGeometry.Part.RIDGE
                    : z > 0 ? NpcRoofGeometry.Part.SOUTH_SLOPE : NpcRoofGeometry.Part.NORTH_SLOPE;
            for (int x = -radius; x <= radius; x++) {
                assertEquals(expected, cells.get(key(x, roofY, z)),
                        label + " has an uncovered roof cell at x=" + x
                                + ", z=" + z + ", y=" + roofY);
            }
        }

        // Both triangular end faces are solid below their sloped roof edges.
        for (int x : new int[]{-radius, radius}) {
            for (int z = -radius; z <= radius; z++) {
                int roofY = NpcRoofGeometry.roofY(radius, wallHeight, z);
                for (int y = wallHeight + 1; y < roofY; y++) {
                    assertEquals(NpcRoofGeometry.Part.GABLE_WALL, cells.get(key(x, y, z)),
                            label + " has an open gable at x=" + x
                                    + ", z=" + z + ", y=" + y);
                }
            }
        }
    }

    private static String key(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }
}
