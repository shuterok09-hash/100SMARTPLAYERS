package dev.shuterok.smartplayers.sim;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deterministic, ordered block-by-block blueprints. The caller persists only the cursor. */
final class NpcConstructionPlan {
    record Placement(BlockPos position, BlockState state) {}

    private NpcConstructionPlan() {}

    static List<Placement> house(BlockPos base, int tier, String woodStyle,
                                 String stoneStyle, boolean useGlass) {
        Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        int radius = switch (tier) { case 1 -> 2; case 2 -> 3; case 3 -> 4; default -> 5; };
        int height = switch (tier) { case 1, 2 -> 2; case 3 -> 3; default -> 4; };
        String suffix = "crimson".equals(woodStyle) || "warped".equals(woodStyle)
                ? "_stem" : "_log";
        Block log = block("minecraft:" + woodStyle + suffix, Blocks.OAK_LOG);
        Block planks = block("minecraft:" + woodStyle + "_planks", Blocks.OAK_PLANKS);
        Block stairs = block("minecraft:" + woodStyle + "_stairs", Blocks.OAK_STAIRS);
        Block fence = block("minecraft:" + woodStyle + "_fence", Blocks.OAK_FENCE);
        Block door = block("minecraft:" + woodStyle + "_door", Blocks.OAK_DOOR);
        BlockState wall = planks.defaultBlockState();
        BlockState stone = block("minecraft:" + stoneStyle, Blocks.COBBLESTONE).defaultBlockState();
        BlockState foundation = tier >= 2 ? stone : Blocks.OAK_PLANKS.defaultBlockState();

        for (int dx = -radius + 1; dx <= radius - 1; dx++) {
            for (int dz = -radius + 1; dz <= radius - 1; dz++) {
                put(blocks, base.offset(dx, 0, dz), wall);
            }
        }

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean perimeter = Math.abs(dx) == radius || Math.abs(dz) == radius;
                if (!perimeter) continue;
                put(blocks, base.offset(dx, 0, dz), foundation);
                for (int dy = 1; dy <= height; dy++) {
                    if (dx == 0 && dz == radius && dy <= 2) continue;
                    boolean window = dy == 2 && (Math.abs(dx) == radius && dz == 0
                            || tier >= 2 && Math.abs(dz) == radius && Math.abs(dx) == 1);
                    if (window) {
                        put(blocks, base.offset(dx, dy, dz),
                                (useGlass ? Blocks.GLASS_PANE : fence).defaultBlockState());
                        continue;
                    }
                    boolean corner = Math.abs(dx) == radius && Math.abs(dz) == radius;
                    if (corner && (dy == 1 || dy == height)) {
                        put(blocks, base.offset(dx, dy, dz), log.defaultBlockState());
                    } else if (tier >= 3 && dy <= (tier >= 4 ? 2 : 1)) {
                        put(blocks, base.offset(dx, dy, dz), stone);
                    } else {
                        put(blocks, base.offset(dx, dy, dz), wall);
                    }
                }
            }
        }

        putDoor(blocks, base.offset(0, 1, radius), door);
        addGableRoof(blocks, base, radius, height, stairs, planks);
        if (tier >= 2) {
            BlockPos porch = base.offset(0, 0, radius + 1);
            for (int dx = -1; dx <= 1; dx++) {
                put(blocks, porch.offset(dx, 0, 0), foundation);
                put(blocks, porch.offset(dx, 1, 0), log.defaultBlockState());
            }
            put(blocks, porch.offset(0, 2, 0), wall);
        }
        if (tier >= 3) {
            int back = -radius + 1;
            for (int dy = height + 1; dy <= height + 3; dy++) {
                put(blocks, base.offset(radius - 1, dy, back), stone);
            }
        }
        if (tier == 4) {
            for (int dx : new int[]{-2, 2}) {
                put(blocks, base.offset(dx, 2, radius), Blocks.IRON_BARS.defaultBlockState());
            }
            for (int dx = -1; dx <= 1; dx++) {
                put(blocks, base.offset(dx, height, radius + 1), fence.defaultBlockState());
            }
        }
        return asList(blocks);
    }

    /**
     * A complete gabled roof. Each roof course spans the full building width;
     * the triangular end walls close the two gable faces so there are no open
     * attic gaps at the sides of the roof.
     */
    private static void addGableRoof(Map<BlockPos, BlockState> blocks, BlockPos base,
                                     int radius, int wallHeight, Block stairs, Block planks) {
        BlockState gable = planks.defaultBlockState();

        // Close both triangular gable ends before laying the roof surfaces.
        for (int x : new int[]{-radius, radius}) {
            for (int z = -radius; z <= radius; z++) {
                int roofY = wallHeight + 1 + radius - Math.abs(z);
                for (int y = wallHeight + 1; y < roofY; y++) {
                    put(blocks, base.offset(x, y, z), gable);
                }
            }
        }

        // Two continuous slopes run from the eaves to one solid ridge.
        for (int z = -radius; z <= radius; z++) {
            int y = wallHeight + 1 + radius - Math.abs(z);
            BlockState roofState = z == 0 ? gable
                    : stairs.defaultBlockState().setValue(
                            StairBlock.FACING, z > 0 ? Direction.SOUTH : Direction.NORTH);
            for (int x = -radius; x <= radius; x++) {
                put(blocks, base.offset(x, y, z), roofState);
            }
        }
    }

    static List<Placement> facility(BlockPos base, String id, String woodStyle, String stoneStyle) {
        Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
        int radius = "enchanting_hall".equals(id) ? 4 : 3;
        String suffix = "crimson".equals(woodStyle) || "warped".equals(woodStyle)
                ? "_stem" : "_log";
        Block log = block("minecraft:" + woodStyle + suffix, Blocks.OAK_LOG);
        Block planks = block("minecraft:" + woodStyle + "_planks", Blocks.OAK_PLANKS);
        Block stairs = block("minecraft:" + woodStyle + "_stairs", Blocks.OAK_STAIRS);
        Block fence = block("minecraft:" + woodStyle + "_fence", Blocks.OAK_FENCE);
        Block door = block("minecraft:" + woodStyle + "_door", Blocks.OAK_DOOR);
        BlockState floor = planks.defaultBlockState();
        BlockState stone = block("minecraft:" + stoneStyle, Blocks.COBBLESTONE).defaultBlockState();

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                boolean edge = Math.abs(dx) == radius || Math.abs(dz) == radius;
                put(blocks, base.offset(dx, 0, dz), edge ? stone : floor);
                if (!edge) continue;
                for (int dy = 1; dy <= 3; dy++) {
                    boolean doorway = dx == 0 && dz == radius && dy <= 2;
                    boolean window = dy == 2 && (Math.abs(dx) == radius && dz == 0
                            || Math.abs(dz) == radius && Math.abs(dx) == 1);
                    if (doorway) continue;
                    BlockState wall = window ? fence.defaultBlockState()
                            : (Math.abs(dx) == radius && Math.abs(dz) == radius
                                ? log.defaultBlockState() : floor);
                    put(blocks, base.offset(dx, dy, dz), wall);
                }
            }
        }
        putDoor(blocks, base.offset(0, 1, radius), door);
        addGableRoof(blocks, base, radius, 3, stairs, planks);

        switch (id) {
            case "farmstead" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.COMPOSTER.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.BARREL.defaultBlockState());
                put(blocks, base.offset(0, 1, 0), Blocks.CAMPFIRE.defaultBlockState());
            }
            case "sawmill" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.STONECUTTER.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.CRAFTING_TABLE.defaultBlockState());
                put(blocks, base.offset(0, 1, -1), Blocks.BARREL.defaultBlockState());
            }
            case "smithy" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.BLAST_FURNACE.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.ANVIL.defaultBlockState());
                put(blocks, base.offset(0, 1, -1), Blocks.GRINDSTONE.defaultBlockState());
                put(blocks, base.offset(0, 1, -2), Blocks.SMITHING_TABLE.defaultBlockState());
            }
            case "workshop" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.CRAFTING_TABLE.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.STONECUTTER.defaultBlockState());
                put(blocks, base.offset(0, 1, -1), Blocks.LOOM.defaultBlockState());
            }
            case "stable" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.COMPOSTER.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.BARREL.defaultBlockState());
                Block gate = block("minecraft:" + woodStyleGate(fence), Blocks.OAK_FENCE_GATE);
                for (int x = -2; x <= 2; x++) {
                    if (x != 0) put(blocks, base.offset(x, 1, 1), fence.defaultBlockState());
                }
                put(blocks, base.offset(0, 1, 1), gate.defaultBlockState());
            }
            case "market" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.BARREL.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.BARREL.defaultBlockState());
                put(blocks, base.offset(0, 1, -1), Blocks.BELL.defaultBlockState());
                put(blocks, base.offset(0, 1, 0), Blocks.LECTERN.defaultBlockState());
            }
            case "warehouse" -> {
                put(blocks, base.offset(-1, 1, -1), Blocks.CHEST.defaultBlockState());
                put(blocks, base.offset(1, 1, -1), Blocks.CHEST.defaultBlockState());
                put(blocks, base.offset(-1, 1, 1), Blocks.BARREL.defaultBlockState());
                put(blocks, base.offset(1, 1, 1), Blocks.BARREL.defaultBlockState());
            }
            case "enchanting_hall" -> {
                put(blocks, base.offset(0, 1, 0), Blocks.ENCHANTING_TABLE.defaultBlockState());
                for (BlockPos shelf : List.of(base.offset(-2, 1, 0), base.offset(2, 1, 0),
                        base.offset(0, 1, -2), base.offset(0, 1, 2),
                        base.offset(-2, 1, -2), base.offset(2, 1, -2),
                        base.offset(-2, 1, 2), base.offset(2, 1, 2),
                        base.offset(-2, 1, -1), base.offset(-2, 1, 1),
                        base.offset(2, 1, -1), base.offset(2, 1, 1),
                        base.offset(-1, 1, -2), base.offset(1, 1, -2),
                        base.offset(-1, 1, 2))) {
                    put(blocks, shelf, Blocks.BOOKSHELF.defaultBlockState());
                }
            }
            case "watchtower" -> {
                put(blocks, base.offset(0, 1, 0), Blocks.LADDER.defaultBlockState());
                put(blocks, base.offset(0, 2, 0), Blocks.LADDER.defaultBlockState());
                put(blocks, base.offset(0, 3, 0), Blocks.LADDER.defaultBlockState());
                for (int dx = -2; dx <= 2; dx++) {
                    for (int dz = -2; dz <= 2; dz++) {
                        if (Math.abs(dx) == 2 || Math.abs(dz) == 2) {
                            put(blocks, base.offset(dx, 4, dz), Blocks.COBBLESTONE_WALL.defaultBlockState());
                        }
                    }
                }
            }
        }
        return asList(blocks);
    }

    private static void putDoor(Map<BlockPos, BlockState> blocks, BlockPos lowerPos, Block door) {
        BlockState lower = door.defaultBlockState()
                .setValue(DoorBlock.FACING, Direction.SOUTH)
                .setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER)
                .setValue(DoorBlock.HINGE, DoorHingeSide.LEFT)
                .setValue(DoorBlock.OPEN, false)
                .setValue(DoorBlock.POWERED, false);
        put(blocks, lowerPos, lower);
        put(blocks, lowerPos.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    private static void put(Map<BlockPos, BlockState> blocks, BlockPos pos, BlockState state) {
        blocks.put(pos.immutable(), state);
    }

    private static List<Placement> asList(Map<BlockPos, BlockState> blocks) {
        List<Placement> result = new ArrayList<>(blocks.size());
        blocks.forEach((position, state) -> result.add(new Placement(position, state)));
        return result;
    }

    private static String woodStyleGate(Block fence) {
        String path = BuiltInRegistries.BLOCK.getKey(fence).getPath();
        return path.endsWith("_fence") ? path.substring(0, path.length() - 6) + "_fence_gate"
                : "oak_fence_gate";
    }

    private static Block block(String id, Block fallback) {
        try {
            Block value = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
            return value == Blocks.AIR ? fallback : value;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }
}
