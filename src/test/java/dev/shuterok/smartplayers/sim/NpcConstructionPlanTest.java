package dev.shuterok.smartplayers.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcConstructionPlanTest {
    @Test
    void everyHouseTierHasAClosedRoofCorrectSlopeAndClearDoorway() {
        BlockPos base = new BlockPos(100, 64, 100);
        for (int tier = 1; tier <= 4; tier++) {
            Map<BlockPos, BlockState> blocks = index(
                    NpcConstructionPlan.house(base, tier, "oak", "cobblestone", false));
            int radius = switch (tier) { case 1 -> 2; case 2 -> 3; case 3 -> 4; default -> 5; };
            int wallHeight = switch (tier) { case 1, 2 -> 2; case 3 -> 3; default -> 4; };

            for (int z = -radius; z <= radius; z++) {
                int roofY = NpcRoofGeometry.roofY(radius, wallHeight, z);
                for (int x = -radius; x <= radius; x++) {
                    BlockState roof = blocks.get(base.offset(x, roofY, z));
                    assertNotNull(roof, "tier " + tier + " roof gap at x=" + x + ", z=" + z);
                    if (z == 0) {
                        assertTrue(roof.is(Blocks.OAK_PLANKS),
                                "tier " + tier + " ridge must be solid");
                    } else {
                        assertTrue(roof.is(Blocks.OAK_STAIRS),
                                "tier " + tier + " slope is not a stair at x=" + x + ", z=" + z);
                        Direction expected = z < 0 ? Direction.SOUTH : Direction.NORTH;
                        assertEquals(expected, roof.getValue(StairBlock.FACING),
                                "tier " + tier + " stair must face uphill toward the ridge");
                    }
                }
            }

            // The two end triangles close every block between the wall and roof line.
            for (int x : new int[]{-radius, radius}) {
                for (int z = -radius; z <= radius; z++) {
                    int roofY = NpcRoofGeometry.roofY(radius, wallHeight, z);
                    for (int y = wallHeight + 1; y < roofY; y++) {
                        BlockState gable = blocks.get(base.offset(x, y, z));
                        assertNotNull(gable, "tier " + tier + " has an open gable");
                        assertTrue(gable.is(Blocks.OAK_PLANKS),
                                "tier " + tier + " gable is not closed with solid planks");
                    }
                }
            }

            BlockState lowerDoor = blocks.get(base.offset(0, 1, radius));
            BlockState upperDoor = blocks.get(base.offset(0, 2, radius));
            assertNotNull(lowerDoor, "tier " + tier + " is missing the lower door half");
            assertNotNull(upperDoor, "tier " + tier + " is missing the upper door half");
            assertTrue(lowerDoor.is(Blocks.OAK_DOOR));
            assertTrue(upperDoor.is(Blocks.OAK_DOOR));
            assertEquals(DoubleBlockHalf.LOWER, lowerDoor.getValue(DoorBlock.HALF));
            assertEquals(DoubleBlockHalf.UPPER, upperDoor.getValue(DoorBlock.HALF));

            if (tier >= 2) {
                assertTrue(blocks.containsKey(base.offset(0, 0, radius + 1)),
                        "tier " + tier + " porch is missing its centre floor");
                assertFalse(blocks.containsKey(base.offset(0, 1, radius + 1)),
                        "tier " + tier + " porch post blocks the entrance");
            }
        }
    }

    @Test
    void everyFacilityShellHasAClosedRoofWithCorrectStairFacing() {
        BlockPos base = new BlockPos(200, 64, 200);
        for (String id : List.of("farmstead", "sawmill", "smithy", "workshop",
                "stable", "market", "warehouse", "watchtower", "enchanting_hall")) {
            int radius = "enchanting_hall".equals(id) ? 4 : 3;
            Map<BlockPos, BlockState> blocks = index(
                    NpcConstructionPlan.facility(base, id, "oak", "cobblestone"));
            for (int z = -radius; z <= radius; z++) {
                int roofY = NpcRoofGeometry.roofY(radius, 3, z);
                for (int x = -radius; x <= radius; x++) {
                    BlockState roof = blocks.get(base.offset(x, roofY, z));
                    assertNotNull(roof, id + " roof gap at x=" + x + ", z=" + z);
                    if (z == 0) {
                        assertTrue(roof.is(Blocks.OAK_PLANKS), id + " ridge is not solid");
                    } else {
                        assertTrue(roof.is(Blocks.OAK_STAIRS), id + " has a missing roof stair");
                        assertEquals(z < 0 ? Direction.SOUTH : Direction.NORTH,
                                roof.getValue(StairBlock.FACING),
                                id + " roof stair faces away from the ridge");
                    }
                }
            }
        }
    }

    private static Map<BlockPos, BlockState> index(List<NpcConstructionPlan.Placement> placements) {
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        for (NpcConstructionPlan.Placement placement : placements) {
            blocks.put(placement.position(), placement.state());
        }
        return blocks;
    }
}
