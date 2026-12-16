package dev.shuterok.smartplayers.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure geometry for closed roofs. Coordinates are deliberately independent of the
 * Minecraft block registry so gaps, overlaps and roof bounds can be unit-tested.
 */
final class NpcRoofGeometry {
    enum Part {
        GABLE_WALL,
        NORTH_SLOPE,
        SOUTH_SLOPE,
        RIDGE,
        FLAT_DECK,
        PARAPET
    }

    record Cell(int x, int y, int z, Part part) {}

    private record Position(int x, int y, int z) {}

    private NpcRoofGeometry() {}

    /**
     * Full-width pitched roof with one-block eaves on all sides. The end triangles
     * close the gable faces; the extra outer course is deliberately lower, producing
     * a visible overhang without exposing the attic.
     */
    static List<Cell> gable(int radius, int wallHeight) {
        if (radius < 1) throw new IllegalArgumentException("roof radius must be positive");
        if (wallHeight < 1) throw new IllegalArgumentException("wall height must be positive");

        Map<Position, Part> cells = new LinkedHashMap<>();

        // Fill the two triangular end walls below the sloped roof surface.
        for (int x : new int[]{-radius, radius}) {
            for (int z = -radius; z <= radius; z++) {
                int roofY = roofY(radius, wallHeight, z);
                for (int y = wallHeight + 1; y < roofY; y++) {
                    cells.put(new Position(x, y, z), Part.GABLE_WALL);
                }
            }
        }

        // Every roof course spans the complete overhang width, including the ridge.
        for (int z = -radius - 1; z <= radius + 1; z++) {
            int y = roofY(radius, wallHeight, z);
            Part part = z == 0 ? Part.RIDGE
                    : z > 0 ? Part.SOUTH_SLOPE : Part.NORTH_SLOPE;
            for (int x = -radius - 1; x <= radius + 1; x++) {
                cells.put(new Position(x, y, z), part);
            }
        }

        return cells(cells);
    }

    /** Closed flat roof deck with a one-block parapet on all four edges. */
    static List<Cell> flatParapet(int radius, int wallHeight) {
        if (radius < 1) throw new IllegalArgumentException("roof radius must be positive");
        if (wallHeight < 1) throw new IllegalArgumentException("wall height must be positive");

        Map<Position, Part> cells = new LinkedHashMap<>();
        int deckY = wallHeight + 1;
        // One-block eaves around the entire deck; the parapet sits on the outer edge.
        for (int x = -radius - 1; x <= radius + 1; x++) {
            for (int z = -radius - 1; z <= radius + 1; z++) {
                cells.put(new Position(x, deckY, z), Part.FLAT_DECK);
                if (Math.abs(x) == radius + 1 || Math.abs(z) == radius + 1) {
                    cells.put(new Position(x, deckY + 1, z), Part.PARAPET);
                }
            }
        }
        return cells(cells);
    }

    private static List<Cell> cells(Map<Position, Part> positions) {
        List<Cell> result = new ArrayList<>(positions.size());
        positions.forEach((position, part) ->
                result.add(new Cell(position.x(), position.y(), position.z(), part)));
        return List.copyOf(result);
    }

    /** Stair FACING points toward the raised/full-block side, i.e. toward the ridge. */
    static net.minecraft.core.Direction stairFacing(Part part) {
        return switch (part) {
            case NORTH_SLOPE -> net.minecraft.core.Direction.SOUTH;
            case SOUTH_SLOPE -> net.minecraft.core.Direction.NORTH;
            default -> throw new IllegalArgumentException(
                    "A solid roof cell does not have a stair facing: " + part);
        };
    }

    static int roofY(int radius, int wallHeight, int z) {
        if (Math.abs(z) > radius) return wallHeight + 1; // outer eave course
        return wallHeight + 1 + radius - Math.abs(z);
    }
}
