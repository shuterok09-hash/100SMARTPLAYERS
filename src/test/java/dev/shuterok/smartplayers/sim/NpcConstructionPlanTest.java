package dev.shuterok.smartplayers.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class NpcConstructionPlanTest {
    private static final BlockPos BASE = new BlockPos(20, 70, -15);

    @Test
    void everyHouseTierHasContinuousRoofSlopesAndClosedGableEnds() {
        for (int tier = 1; tier <= NpcHouseBuilder.MAX_TIER; tier++) {
            int radius = switch (tier) {
                case 1 -> 2;
                case 2 -> 3;
                case 3 -> 4;
                default -> 5;
            };
            int wallHeight = switch (tier) {
                case 1, 2 -> 2;
                case 3 -> 3;
                default -> 4;
            };

            Map<BlockPos, BlockState> blocks = index(NpcConstructionPlan.house(
                    BASE, tier, "spruce", "stone_bricks", true));

            assertGableRoof(blocks, radius, wallHeight,
                    Blocks.SPRUCE_PLANKS, Blocks.SPRUCE_STAIRS, "house tier " + tier);
        }
    }

    @Test
    void everyFacilityBlueprintHasAContinuousRoof() {
        for (String id : List.of("farmstead", "sawmill", "smithy", "workshop",
                "stable", "market", "warehouse", "enchanting_hall", "watchtower")) {
            int radius = "enchanting_hall".equals(id) ? 4 : 3;
            Map<BlockPos, BlockState> blocks = index(
                    NpcConstructionPlan.facility(BASE, id, "oak", "cobblestone"));

            assertGableRoof(blocks, radius, 3,
                    Blocks.OAK_PLANKS, Blocks.OAK_STAIRS, "facility " + id);
        }
    }

    private static Map<BlockPos, BlockState> index(List<NpcConstructionPlan.Placement> placements) {
        Map<BlockPos, BlockState> result = new HashMap<>();
        for (NpcConstructionPlan.Placement placement : placements) {
            result.put(placement.position(), placement.state());
        }
        return result;
    }

    private static void assertGableRoof(Map<BlockPos, BlockState> blocks, int radius,
                                        int wallHeight, net.minecraft.world.level.block.Block ridge,
                                        net.minecraft.world.level.block.Block stair, String label) {
        for (int z = -radius; z <= radius; z++) {
            int roofY = wallHeight + 1 + radius - Math.abs(z);
            for (int x = -radius; x <= radius; x++) {
                BlockState state = blocks.get(BASE.offset(x, roofY, z));
                assertNotNull(state, label + " has an uncovered roof cell at x=" + x
                        + ", z=" + z + ", y=" + roofY);
                assertTrue(state.is(z == 0 ? ridge : stair),
                        label + " has the wrong roof block at x=" + x + ", z=" + z);
            }
        }

        // The two triangular end faces must be filled below the roof surface,
        // otherwise the roof is covered from above but open from the gable sides.
        for (int x : new int[]{-radius, radius}) {
            for (int z = -radius; z <= radius; z++) {
                int roofY = wallHeight + 1 + radius - Math.abs(z);
                for (int y = wallHeight + 1; y < roofY; y++) {
                    BlockState state = blocks.get(BASE.offset(x, y, z));
                    assertNotNull(state, label + " has an open gable at x=" + x
                            + ", z=" + z + ", y=" + y);
                    assertTrue(state.is(ridge),
                            label + " gable is not filled with its wall material");
                }
            }
        }
    }
}
