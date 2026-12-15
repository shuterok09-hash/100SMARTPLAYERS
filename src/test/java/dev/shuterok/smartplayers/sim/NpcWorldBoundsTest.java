package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcWorldBoundsTest {
    @Test
    void worldIsTwoThousandBlocksWideWithOneThousandBlocksFromSpawnToEachSide() {
        assertEquals(2000, NpcSimulation.WORLD_SIZE);
        assertEquals(-1000, WorldBoundaryWalls.MIN_WALL_BLOCK);
        assertEquals(999, WorldBoundaryWalls.MAX_WALL_BLOCK);
        assertEquals(-63, WorldBoundaryWalls.MIN_WALL_CHUNK);
        assertEquals(62, WorldBoundaryWalls.MAX_WALL_CHUNK);
        assertEquals(-999, NpcSimulation.clamp(-1000));
        assertEquals(998, NpcSimulation.clamp(1000));
        assertEquals(-120, NpcSimulation.clamp(-120));
        assertEquals(120, NpcSimulation.clamp(120));
    }
}
