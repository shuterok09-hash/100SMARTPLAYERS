package dev.shuterok.smartplayers.sim;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure geometry for a closed, full-width gable roof. Keeping the coordinates
 * independent of Minecraft block registries lets the roof layout be exhaustively
 * unit-tested without starting a game server.
 */
final class NpcRoofGeometry {
    enum Part {
        GABLE_WALL,
        NORTH_SLOPE,
        SOUTH_SLOPE,
        RIDGE
    }

    record Cell(int x, int y, int z, Part part) {}

    private record Position(int x, int y, int z) {}

    private NpcRoofGeometry() {}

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

        // Every course spans the whole house width; the centre course is the ridge.
        for (int z = -radius; z <= radius; z++) {
            int y = roofY(radius, wallHeight, z);
            Part part = z == 0 ? Part.RIDGE
                    : z > 0 ? Part.SOUTH_SLOPE : Part.NORTH_SLOPE;
            for (int x = -radius; x <= radius; x++) {
                cells.put(new Position(x, y, z), part);
            }
        }

        List<Cell> result = new ArrayList<>(cells.size());
        cells.forEach((position, part) ->
                result.add(new Cell(position.x(), position.y(), position.z(), part)));
        return List.copyOf(result);
    }

    /** Stair FACING points toward the raised/full-block side, which must face the ridge. */
    static net.minecraft.core.Direction stairFacing(Part part) {
        return switch (part) {
            // On the north side the ridge is south; on the south side it is north.
            case NORTH_SLOPE -> net.minecraft.core.Direction.SOUTH;
            case SOUTH_SLOPE -> net.minecraft.core.Direction.NORTH;
            case GABLE_WALL, RIDGE -> throw new IllegalArgumentException(
                    "A solid roof cell does not have a stair facing: " + part);
        };
    }

    static int roofY(int radius, int wallHeight, int z) {
        return wallHeight + 1 + radius - Math.abs(z);
    }
}
