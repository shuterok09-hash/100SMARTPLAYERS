package dev.shuterok.smartplayers.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcWorldBoundsTest {
    @Test
    void worldSizeAndNpcMovementStayInsideTheSameNearlyFullBorder() {
        assertEquals(1000, NpcSimulation.WORLD_SIZE);
        assertEquals(-499, NpcSimulation.clamp(-1000));
        assertEquals(499, NpcSimulation.clamp(1000));
        assertEquals(-120, NpcSimulation.clamp(-120));
        assertEquals(120, NpcSimulation.clamp(120));
    }
}
