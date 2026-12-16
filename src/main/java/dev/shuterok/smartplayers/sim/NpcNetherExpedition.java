package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Persisted, real-block Nether expeditions. Portal frames are assembled from actual
 * obsidian, ignited with a real flint-and-steel ItemStack, and entered by vanilla entity
 * portal handling. No dimension, chunk or terrain is created by this controller.
 */
public final class NpcNetherExpedition {
    private static final String STATE = "nether_expedition_state";
    private static final String FRAME = "nether_expedition_frame";
    private static final String STARTED = "nether_expedition_started";
    private static final String IGNITION = "nether_expedition_ignition";
    private static final String RETURN_PORTAL = "nether_return_portal";
    private static final String RETURN_SCAN = "nether_return_portal_next_scan";
    private static final String STRUCTURE_TARGET = "nether_structure_target";
    private static final String STRUCTURE_TARGET_TYPE = "nether_structure_target_type";
    private static final String STRUCTURE_NEXT_SCAN = "nether_structure_next_scan";
    private static final String STRUCTURE_CHEST_NEXT_SCAN = "nether_structure_chest_next_scan";
    private static final String STRUCTURE_CHEST_SWEEP_STEP = "nether_structure_chest_sweep_step";
    private static final String BARTER_ITEM = "nether_barter_item_uuid";
    private static final int STRUCTURE_CHEST_SEARCH_RADIUS = 8;
    private static final int STRUCTURE_CHEST_VERTICAL_RADIUS = 16;
    // A persisted 5x5 sweep covers large fortress/bastion footprints without scanning
    // every block in the structure in a single server tick.
    private static final int[][] STRUCTURE_CHEST_SWEEP_OFFSETS = {
            {0, 0},
            {0, -16}, {16, 0}, {0, 16}, {-16, 0},
            {-16, -16}, {16, -16}, {16, 16}, {-16, 16},
            {0, -32}, {32, 0}, {0, 32}, {-32, 0},
            {-16, -32}, {16, -32}, {32, -16}, {32, 16},
            {16, 32}, {-16, 32}, {-32, 16}, {-32, -16},
            {-32, -32}, {32, -32}, {32, 32}, {-32, 32}
    };
    private static final int STRUCTURE_SEARCH_CHUNKS = 8;
    private static final long STRUCTURE_RESCAN_TICKS = 6_000L;
    private static final int FRAME_BLOCKS = 10;
    private static final int MIN_FOOD = 6;
    private static final int RETURN_INVENTORY_SLOTS = 30;
    private static final long MAX_EXCURSION_TICKS = 36_000L;

    private NpcNetherExpedition() {
    }

    private record PortalFrame(BlockPos base, Direction.Axis axis) {
    }

    public static boolean needsObsidian(NpcProfile profile) {
        return expeditionReadyNpc(profile) && state(profile).equals("idle")
                && profile.countItem("minecraft:obsidian") < FRAME_BLOCKS
                && profile.hunger >= 35 && profile.health >= 12;
    }

    public static boolean needsFlint(NpcProfile profile) {
        return expeditionReadyNpc(profile) && state(profile).equals("idle")
                && profile.countItem("minecraft:flint_and_steel") == 0
                && profile.hunger >= 35 && profile.health >= 12;
    }

    /** Called by both live and virtual miners to prioritize real portal ingredients. */
    public static BlockPos findPortalMaterialTarget(ServerLevel level, BlockPos origin,
                                                     NpcProfile profile, int radius) {
        if (level == null || origin == null || profile == null || !expeditionReadyNpc(profile)) return null;
        String wanted = needsObsidian(profile) ? "obsidian"
                : needsFlint(profile) ? "gravel" : "";
        if (wanted.isBlank()) return null;

        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                BlockPos probe = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(probe)) continue;
                for (int dy = -8; dy <= 4; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)) continue;
                    boolean match = "obsidian".equals(wanted)
                            ? level.getBlockState(candidate).is(Blocks.OBSIDIAN)
                            : level.getBlockState(candidate).is(Blocks.GRAVEL);
                    if (!match) continue;
                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Uses a real water bucket on a real source-lava block. Vanilla fluid updates
     * perform the lava-to-obsidian conversion; the NPC only handles bucket contents.
     */
    /** A scheduled portal-material operation, rather than a free-running brain side effect. */
    public static boolean needsPortalMaterialWork(ServerLevel level, NpcProfile profile, long now) {
        if (level == null || profile == null
                || !NpcDimensionPolicy.OVERWORLD.equals(level.dimension().identifier().toString())
                || now < readLong(profile, "nether_material_next_action", 0L)) return false;
        String ownedWater = sites(profile).getOrDefault("nether_expedition_water", "");
        return !ownedWater.isBlank() || needsObsidian(profile);
    }

    public static boolean preparePortalMaterials(ServerLevel level, SmartPlayerEntity npc,
                                                 NpcProfile profile) {
        if (level == null || profile == null
                || !NpcDimensionPolicy.OVERWORLD.equals(level.dimension().identifier().toString())) return false;
        long now = level.getGameTime();
        if (now < readLong(profile, "nether_material_next_action", 0L)) return false;
        writeLong(profile, "nether_material_next_action", now + 100L);

        String ownedWater = sites(profile).getOrDefault("nether_expedition_water", "");
        if (!ownedWater.isBlank()) {
            BlockPos waterSource = decodePosition(ownedWater);
            if (waterSource == null) {
                sites(profile).remove("nether_expedition_water");
            } else if (!level.hasChunkAt(waterSource)) {
                // Keep the ownership record until the naturally loaded chunk returns.
                return false;
            } else if (level.getBlockState(waterSource).is(Blocks.WATER)
                    && level.getFluidState(waterSource).isSource()) {
                if (hasAdjacentObsidian(level, waterSource)
                        && profile.countItem("minecraft:bucket") > 0
                        && profile.canAddItem("minecraft:water_bucket", 1)
                        && profile.takeItem("minecraft:bucket", 1)) {
                    level.setBlock(waterSource, Blocks.AIR.defaultBlockState(), 3);
                    profile.addItem("minecraft:water_bucket", 1);
                    sites(profile).remove("nether_expedition_water");
                    profile.lastAction = "recovered the water bucket after forming real obsidian";
                    return true;
                }
                return false;
            } else {
                sites(profile).remove("nether_expedition_water");
            }
        }

        // Finish restoring any placed water above before deciding whether more obsidian is needed.
        if (!needsObsidian(profile)) return false;
        BlockPos origin = npc == null ? new BlockPos(profile.x, profile.y, profile.z) : npc.blockPosition();

        if (profile.countItem("minecraft:water_bucket") > 0) {
            LavaContact contact = findLavaContact(level, origin);
            if (contact != null && profile.canAddItem("minecraft:bucket", 1)
                    && profile.takeItem("minecraft:water_bucket", 1)) {
                if (!level.setBlock(contact.water(), Blocks.WATER.defaultBlockState(), 3)) {
                    profile.addItem("minecraft:water_bucket", 1);
                    return false;
                }
                profile.addItem("minecraft:bucket", 1);
                sites(profile).put("nether_expedition_water",
                        contact.water().getX() + "|" + contact.water().getY() + "|" + contact.water().getZ());
                profile.lastAction = "poured a real water bucket beside source lava to create obsidian";
                return true;
            }
        }

        if (profile.countItem("minecraft:bucket") > 0
                && profile.countItem("minecraft:water_bucket") == 0) {
            BlockPos source = findSourceWater(level, origin);
            if (source != null && profile.canAddItem("minecraft:water_bucket", 1)
                    && profile.takeItem("minecraft:bucket", 1)) {
                level.setBlock(source, Blocks.AIR.defaultBlockState(), 3);
                profile.addItem("minecraft:water_bucket", 1);
                profile.lastAction = "filled an empty bucket from a real source-water block";
                return true;
            }
        }
        return false;
    }

    private record LavaContact(BlockPos lava, BlockPos water) {
    }

    private static LavaContact findLavaContact(ServerLevel level, BlockPos origin) {
        for (int dx = -14; dx <= 14; dx++) {
            for (int dz = -14; dz <= 14; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.OVERWORLD, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -40; dy <= 4; dy++) {
                    BlockPos lava = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(lava) || !level.getBlockState(lava).is(Blocks.LAVA)
                            || !level.getFluidState(lava).isSource()) continue;
                    for (Direction direction : Direction.Plane.HORIZONTAL) {
                        BlockPos water = lava.relative(direction);
                        if (!level.hasChunkAt(water) || !level.getWorldBorder().isWithinBounds(water)
                                || !level.getBlockState(water).isAir()
                                || !level.getFluidState(water).isEmpty()) continue;
                        return new LavaContact(lava, water);
                    }
                }
            }
        }
        return null;
    }

    private static BlockPos findSourceWater(ServerLevel level, BlockPos origin) {
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.OVERWORLD, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int dy = -8; dy <= 4; dy++) {
                    BlockPos water = new BlockPos(x, origin.getY() + dy, z);
                    if (level.hasChunkAt(water) && level.getBlockState(water).is(Blocks.WATER)
                            && level.getFluidState(water).isSource()) return water;
                }
            }
        }
        return null;
    }

    private static boolean hasAdjacentObsidian(ServerLevel level, BlockPos water) {
        for (Direction direction : Direction.values()) {
            BlockPos adjacent = water.relative(direction);
            if (level.hasChunkAt(adjacent) && level.getBlockState(adjacent).is(Blocks.OBSIDIAN)) return true;
        }
        return false;
    }

    private static BlockPos decodePosition(String encoded) {
        String[] parts = encoded == null ? new String[0] : encoded.split("\\|");
        if (parts.length != 3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static boolean shouldStart(NpcProfile profile) {
        if (!expeditionReadyNpc(profile) || !state(profile).equals("idle")) return false;
        return profile.countItem("minecraft:obsidian") >= FRAME_BLOCKS
                && profile.countItem("minecraft:flint_and_steel") > 0
                && profile.totalFood() >= MIN_FOOD
                && profile.hunger >= 45
                && profile.health >= 16;
    }

    /**
     * Portal placement, dimension transit and Nether structure exploration all depend on
     * real block/entity interactions. Keep the saved NPC materialized while its chunk is
     * naturally loaded; never substitute virtual inventory/dimension changes for these phases.
     */
    public static boolean requiresPhysicalPresence(NpcProfile profile) {
        if (profile == null) return false;
        String phase = state(profile);
        return phase.equals("site_search") || phase.equals("building")
                || phase.equals("entering") || phase.equals("returning")
                || phase.equals("exploring")
                || (phase.equals("idle") && shouldStart(profile));
    }

    /** Portal frame construction and portal entry may only progress in a ticking real world. */
    public static boolean requiresLoadedWorld(NpcProfile profile) {
        if (profile == null) return false;
        String phase = state(profile);
        return phase.equals("site_search") || phase.equals("building")
                || phase.equals("entering") || phase.equals("returning")
                || (phase.equals("idle") && shouldStart(profile));
    }

    /** Only portal construction, portal transit and a return journey pre-empt ordinary work. */
    public static boolean needsExecution(ServerLevel level, NpcProfile profile) {
        if (level == null || profile == null) return false;
        String current = level.dimension().identifier().toString();
        String phase = state(profile);
        if (phase.equals("building") || phase.equals("entering") || phase.equals("returning")
                || phase.equals("site_search")) return true;
        if (phase.equals("idle") && NpcDimensionPolicy.OVERWORLD.equals(current)
                && shouldStart(profile)) return true;
        return phase.equals("exploring") && NpcDimensionPolicy.isNether(current)
                && (shouldReturn(level, profile)
                || readPosition(profile, STRUCTURE_TARGET) != null
                || level.getGameTime() >= readLong(profile, STRUCTURE_NEXT_SCAN, 0L));
    }

    /**
     * Called during the live brain's expedition task. A true return means the expedition
     * owns this work cycle; false lets the normal survival/harvesting brain continue.
     */
    public static boolean tickLive(ServerLevel level, SmartPlayerEntity npc,
                                   NpcProfile profile, long now) {
        if (level == null || npc == null || profile == null || !profile.alive) return false;
        String dimension = level.dimension().identifier().toString();
        String phase = state(profile);

        if (phase.equals("idle") && NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
            if (!shouldStart(profile)) return false;
            setState(profile, "site_search");
            profile.lastAction = "preparing a real Nether portal";
            return true;
        }

        if (phase.equals("exploring") && NpcDimensionPolicy.isNether(dimension)) {
            // Bartering is part of the expedition work cycle, not an unrelated inventory
            // mutation that can run during crafting, gathering or combat.
            if (maintainPiglinBarter(level, npc, profile, now)) return true;
            if (shouldReturn(level, profile)) {
                setState(profile, "returning");
                profile.lastAction = "returning to the Overworld portal";
                return true;
            }
            return tickNetherStructureObjective(level, npc, profile, now);
        }

        if (phase.equals("site_search") || phase.equals("building")) {
            if (!NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
                if (NpcDimensionPolicy.isNether(dimension)) {
                    beginExploration(level, npc, profile, now);
                    return true;
                }
                setState(profile, "idle");
                return false;
            }
            PortalFrame frame = decodeFrame(profile);
            if (frame == null) {
                frame = findPortalSite(level, npc.blockPosition());
                if (frame == null) {
                    profile.lastAction = "waiting for a naturally loaded, safe portal site";
                    return true;
                }
                encodeFrame(profile, frame);
                setState(profile, "building");
                profile.lastAction = "found a safe location for the Overworld portal";
                return true;
            }
            if (!standAtSite(level, npc, frame)) return true;

            List<BlockPos> frameBlocks = frameBlocks(frame);
            for (BlockPos position : frameBlocks) {
                if (!level.hasChunkAt(position)
                        || !level.getWorldBorder().isWithinBounds(position)) {
                    profile.lastAction = "portal construction paused at an unloaded or out-of-bounds block";
                    return true;
                }
                if (level.getBlockState(position).is(Blocks.OBSIDIAN)) continue;
                if (!level.getBlockState(position).isAir()) {
                    removeFrame(profile);
                    setState(profile, "site_search");
                    profile.lastAction = "portal site became obstructed; finding another safe location";
                    return true;
                }
                if (!profile.takeItem("minecraft:obsidian", 1)) {
                    setState(profile, "idle");
                    profile.lastAction = "collecting the remaining obsidian for the Nether portal";
                    return false;
                }
                level.setBlock(position, Blocks.OBSIDIAN.defaultBlockState(), 3);
                profile.lastAction = "placed an actual obsidian portal-frame block";
                return true;
            }

            if (portalExists(level, frame)) {
                setState(profile, "entering");
                profile.lastAction = "activated the real Nether portal";
                return true;
            }
            return ignitePortal(level, npc, profile, frame);
        }

        if (phase.equals("entering")) {
            if (NpcDimensionPolicy.isNether(dimension)) {
                beginExploration(level, npc, profile, now);
                return true;
            }
            if (!NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
                setState(profile, "idle");
                return false;
            }
            PortalFrame frame = decodeFrame(profile);
            if (frame == null || !portalExists(level, frame)) {
                setState(profile, "site_search");
                profile.lastAction = "the portal frame needs repair before travel";
                return true;
            }
            BlockPos entrance = portalCenter(frame);
            if (!level.hasChunkAt(entrance)) {
                profile.lastAction = "waiting for the portal chunk to be naturally loaded";
                return true;
            }
            return walkIntoPortal(npc, entrance, now, profile);
        }

        if (phase.equals("returning")) {
            if (NpcDimensionPolicy.OVERWORLD.equals(dimension)) {
                setState(profile, "idle");
                removeFrame(profile);
                profile.lastAction = "returned to the Overworld with Nether resources";
                return true;
            }
            if (!NpcDimensionPolicy.isNether(dimension)) {
                setState(profile, "idle");
                return false;
            }
            BlockPos portal = readPosition(profile, RETURN_PORTAL);
            if (portal != null && level.hasChunkAt(portal)
                    && level.getBlockState(portal).is(Blocks.NETHER_PORTAL)) {
                return walkIntoPortal(npc, portal, now, profile);
            }
            if (now >= readLong(profile, RETURN_SCAN, 0L)) {
                BlockPos nearbyPortal = findNearestPortal(level, npc.blockPosition(), 8);
                writeLong(profile, RETURN_SCAN, now + 100L);
                if (nearbyPortal != null) {
                    writePosition(profile, RETURN_PORTAL, nearbyPortal);
                    return walkIntoPortal(npc, nearbyPortal, now, profile);
                }
            }
            if (portal == null) {
                PortalFrame original = decodeFrame(profile);
                if (original != null) {
                    int targetX = NpcDimensionPolicy.overworldToNether(original.base().getX() + 1);
                    int targetZ = NpcDimensionPolicy.overworldToNether(original.base().getZ() + 1);
                    BlockPos waypoint = netherWaypoint(level, npc.blockPosition(), targetX,
                            original.base().getY(), targetZ);
                    if (waypoint != null) {
                        moveTo(npc, waypoint, now, profile, "returning toward the saved Nether portal");
                        return true;
                    }
                }
            } else {
                BlockPos waypoint = netherWaypoint(level, npc.blockPosition(),
                        portal.getX(), portal.getY(), portal.getZ());
                if (waypoint != null) {
                    moveTo(npc, waypoint, now, profile, "returning to the saved portal");
                    return true;
                }
            }
            profile.lastAction = "waiting for a naturally loaded route to the return portal";
            return true;
        }

        return false;
    }

    /**
     * Search only the bounded Nether play area for real vanilla fortress and bastion starts.
     * findNearestMapStructure consults the world's structure data; it does not teleport the NPC,
     * synthesize a structure, or request chunks outside the map.
     */
    public static BlockPos findNearestStructureWithinBounds(ServerLevel level, BlockPos origin,
                                                              String structureId) {
        if (level == null || origin == null
                || !NpcDimensionPolicy.isNether(level.dimension().identifier().toString())
                || !NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER,
                    origin.getX(), origin.getZ())) return null;
        if (!"fortress".equals(structureId) && !"bastion_remnant".equals(structureId)) return null;

        ResourceKey<Structure> key = ResourceKey.create(Registries.STRUCTURE,
                Identifier.withDefaultNamespace(structureId));
        Holder<Structure> structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                .getOrThrow(key);
        int searchRadius = structureSearchRadiusWithinBounds(origin);
        if (searchRadius < 0) return null;
        BlockPos found = level.findNearestMapStructure(HolderSet.direct(structure), origin,
                searchRadius, false);
        if (found == null
                || !NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER,
                    found.getX(), found.getZ())) return null;
        return found.immutable();
    }

    /**
     * Returns the largest vanilla structure-search chunk radius whose complete square
     * chunk window remains inside the Nether NPC coordinate envelope. Returning -1
     * means even the origin's full chunk crosses the travel boundary.
     */
    public static int structureSearchRadiusWithinBounds(BlockPos origin) {
        if (origin == null || !NpcDimensionPolicy.withinTravelBounds(
                NpcDimensionPolicy.NETHER, origin.getX(), origin.getZ())) return -1;
        int chunkX = origin.getX() >> 4;
        int chunkZ = origin.getZ() >> 4;
        int minAllowed = -NpcDimensionPolicy.NETHER_RETURN_RADIUS;
        int maxAllowed = NpcDimensionPolicy.NETHER_RETURN_RADIUS;
        for (int radius = STRUCTURE_SEARCH_CHUNKS; radius >= 0; radius--) {
            int minX = (chunkX - radius) << 4;
            int maxX = ((chunkX + radius + 1) << 4) - 1;
            int minZ = (chunkZ - radius) << 4;
            int maxZ = ((chunkZ + radius + 1) << 4) - 1;
            if (minX >= minAllowed && maxX <= maxAllowed
                    && minZ >= minAllowed && maxZ <= maxAllowed) return radius;
        }
        return -1;
    }

    /**
     * Loot only vanilla chests that the structure manager identifies as pieces of the
     * currently targeted fortress/bastion. Unopened vanilla loot tables are rolled by the
     * chest itself; all resulting ItemStacks are transferred intact into the NPC inventory.
     */
    private static boolean lootNearbyStructureChest(ServerLevel level, SmartPlayerEntity npc,
                                                    NpcProfile profile, String structureId, long now) {
        if (now < readLong(profile, STRUCTURE_CHEST_NEXT_SCAN, 0L)) return false;
        writeLong(profile, STRUCTURE_CHEST_NEXT_SCAN, now + 40L);

        ResourceKey<Structure> key = ResourceKey.create(Registries.STRUCTURE,
                Identifier.withDefaultNamespace(structureId));
        Structure structure = level.registryAccess().lookupOrThrow(Registries.STRUCTURE)
                .getOrThrow(key).value();
        BlockPos origin = npc.blockPosition();
        int minY = Math.max(level.getMinY() + 1, origin.getY() - STRUCTURE_CHEST_VERTICAL_RADIUS);
        int maxY = Math.min(level.getMaxY() - 2, origin.getY() + STRUCTURE_CHEST_VERTICAL_RADIUS);

        for (int dx = -STRUCTURE_CHEST_SEARCH_RADIUS; dx <= STRUCTURE_CHEST_SEARCH_RADIUS; dx++) {
            for (int dz = -STRUCTURE_CHEST_SEARCH_RADIUS; dz <= STRUCTURE_CHEST_SEARCH_RADIUS; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, x, z)
                        || !level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;
                for (int y = minY; y <= maxY; y++) {
                    BlockPos chestPos = new BlockPos(x, y, z);
                    if (!level.hasChunkAt(chestPos)) continue;
                    var state = level.getBlockState(chestPos);
                    if (!state.is(Blocks.CHEST) && !state.is(Blocks.TRAPPED_CHEST)) continue;
                    if (level.structureManager().getStructureWithPieceAt(
                            chestPos.getX(), chestPos.getY(), chestPos.getZ(), structure) == null) continue;
                    if (!(level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest)) continue;

                    // This is the same lazy vanilla loot-table roll used when a player opens
                    // the chest. Passing null means no fake player luck or advancement trigger.
                    chest.unpackLootTable(null);
                    for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                        ItemStack current = chest.getItem(slot);
                        if (current.isEmpty()) continue;
                        ItemStack removed = chest.removeItem(slot, current.getCount());
                        if (removed.isEmpty()) continue;

                        int accepted = profile.addStack(removed, level.registryAccess());
                        if (accepted < removed.getCount()) {
                            ItemStack remainder = removed.copy();
                            remainder.setCount(removed.getCount() - accepted);
                            chest.setItem(slot, remainder);
                        }
                        if (accepted <= 0) {
                            profile.lastAction = "waiting for inventory space before looting the Nether structure chest";
                            chest.setChanged();
                            return true;
                        }
                        if (accepted > 0) {
                            chest.setChanged();
                            level.sendBlockUpdated(chestPos, state, state, 3);
                            profile.lastAction = "looted a real " + ("fortress".equals(structureId)
                                    ? "Nether fortress" : "bastion") + " chest";
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean tickNetherStructureObjective(ServerLevel level, SmartPlayerEntity npc,
                                                         NpcProfile profile, long now) {
        BlockPos target = readPosition(profile, STRUCTURE_TARGET);
        String targetType = sites(profile).getOrDefault(STRUCTURE_TARGET_TYPE, "");
        if (target == null || (!"fortress".equals(targetType)
                && !"bastion_remnant".equals(targetType))) {
            sites(profile).remove(STRUCTURE_TARGET);
            sites(profile).remove(STRUCTURE_TARGET_TYPE);
            writeLong(profile, STRUCTURE_CHEST_SWEEP_STEP, 0L);
            if (now < readLong(profile, STRUCTURE_NEXT_SCAN, 0L)) return false;

            BlockPos origin = npc.blockPosition();
            BlockPos fortress = sites(profile).containsKey("nether_fortress_visited")
                    ? null : findNearestStructureWithinBounds(level, origin, "fortress");
            BlockPos bastion = sites(profile).containsKey("nether_bastion_visited")
                    ? null : findNearestStructureWithinBounds(level, origin, "bastion_remnant");
            if (fortress == null && bastion == null) {
                writeLong(profile, STRUCTURE_NEXT_SCAN, now + STRUCTURE_RESCAN_TICKS);
                profile.lastAction = "scouted the bounded Nether area; no unvisited fortress or bastion was found";
                return false;
            }

            double originX = origin.getX() + 0.5D;
            double originZ = origin.getZ() + 0.5D;
            boolean chooseFortress = fortress != null && (bastion == null
                    || fortress.distToCenterSqr(originX, origin.getY(), originZ)
                    <= bastion.distToCenterSqr(originX, origin.getY(), originZ));
            target = chooseFortress ? fortress : bastion;
            targetType = chooseFortress ? "fortress" : "bastion_remnant";
            writePosition(profile, STRUCTURE_TARGET, target);
            sites(profile).put(STRUCTURE_TARGET_TYPE, targetType);
            writeLong(profile, STRUCTURE_CHEST_SWEEP_STEP, 0L);
            writeLong(profile, STRUCTURE_CHEST_NEXT_SCAN, now);
        }

        if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER,
                target.getX(), target.getZ())) {
            sites(profile).remove(STRUCTURE_TARGET);
            sites(profile).remove(STRUCTURE_TARGET_TYPE);
            writeLong(profile, STRUCTURE_CHEST_SWEEP_STEP, 0L);
            writeLong(profile, STRUCTURE_NEXT_SCAN, now + STRUCTURE_RESCAN_TICKS);
            profile.lastAction = "discarded a Nether structure target outside the world boundary";
            return true;
        }

        long sweepStep = readLong(profile, STRUCTURE_CHEST_SWEEP_STEP, 0L);
        if (sweepStep >= STRUCTURE_CHEST_SWEEP_OFFSETS.length) {
            sites(profile).put("nether_" + targetType + "_visited", "true");
            sites(profile).remove(STRUCTURE_TARGET);
            sites(profile).remove(STRUCTURE_TARGET_TYPE);
            writeLong(profile, STRUCTURE_CHEST_SWEEP_STEP, 0L);
            writeLong(profile, STRUCTURE_NEXT_SCAN, now + 1_200L);
            profile.lastAction = "searched the loaded areas of a real Nether "
                    + ("fortress".equals(targetType) ? "fortress" : "bastion remnant");
            return true;
        }

        int targetX = target.getX() + STRUCTURE_CHEST_SWEEP_OFFSETS[(int) sweepStep][0];
        int targetZ = target.getZ() + STRUCTURE_CHEST_SWEEP_OFFSETS[(int) sweepStep][1];
        if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, targetX, targetZ)) {
            writeLong(profile, STRUCTURE_CHEST_SWEEP_STEP, sweepStep + 1L);
            return true;
        }

        BlockPos origin = npc.blockPosition();
        long dx = (long) origin.getX() - targetX;
        long dz = (long) origin.getZ() - targetZ;
        if (dx * dx + dz * dz > 25L) {
            BlockPos waypoint = netherWaypoint(level, origin, targetX, origin.getY(), targetZ);
            if (waypoint == null) {
                profile.lastAction = "waiting for naturally loaded chunks along the Nether structure sweep";
                return true;
            }
            moveTo(npc, waypoint, now, profile, "searching a loaded section of a Nether "
                    + ("fortress".equals(targetType) ? "fortress" : "bastion remnant"));
            return true;
        }

        // Do not advance to the next sector until this one has actually been scanned.
        // If a chest is full or contains unaccepted stacks, the same sector is retried.
        if (now < readLong(profile, STRUCTURE_CHEST_NEXT_SCAN, 0L)) return true;
        if (lootNearbyStructureChest(level, npc, profile, targetType, now)) return true;

        writeLong(profile, STRUCTURE_CHEST_SWEEP_STEP, sweepStep + 1L);
        profile.lastAction = "finished scanning one loaded section of a Nether "
                + ("fortress".equals(targetType) ? "fortress" : "bastion remnant");
        return true;
    }

    /** During a Nether expedition, barter by dropping a real gold item beside a real Piglin. */
    public static boolean maintainPiglinBarter(ServerLevel level, SmartPlayerEntity npc,
                                            NpcProfile profile, long now) {
        if (level == null || npc == null || profile == null || npc.level() != level
                || !NpcDimensionPolicy.isNether(level.dimension().identifier().toString())
                || !state(profile).equals("exploring")
                || profile.countItem("minecraft:gold_ingot") <= 0) return false;
        boolean hasPreviousBarter = sites(profile).containsKey("nether_last_barter");
        long last = readLong(profile, "nether_last_barter", 0L);
        String outstandingId = sites(profile).getOrDefault(BARTER_ITEM, "");
        if (!outstandingId.isBlank()) {
            boolean stillExists = false;
            try {
                var outstanding = level.getEntity(java.util.UUID.fromString(outstandingId));
                stillExists = outstanding instanceof ItemEntity item && item.isAlive();
            } catch (IllegalArgumentException ignored) {
                sites(profile).remove(BARTER_ITEM);
            }
            // Once a Piglin picks up the gold, give vanilla bartering ample time to finish.
            if (stillExists || now - last < 2_400L) return false;
            sites(profile).remove(BARTER_ITEM);
        }
        if (hasPreviousBarter && (now < last || now - last < 200L)) return false;

        List<net.minecraft.world.entity.monster.piglin.Piglin> piglins =
                nearbyAdultPiglins(level, npc, 12.0D);
        if (piglins.isEmpty()) {
            profile.lastAction = "barter deferred: no adult Piglin is present in loaded entity sections";
            return false;
        }
        var piglin = piglins.stream()
                .min(java.util.Comparator.comparingDouble(npc::distanceToSqr))
                .orElse(null);
        if (piglin == null) {
            profile.lastAction = "barter deferred: no valid adult Piglin target";
            return false;
        }

        if (!profile.takeItem("minecraft:gold_ingot", 1)) {
            profile.lastAction = "barter deferred: gold ingot was no longer in inventory";
            return false;
        }
        Direction dropDirection = piglin.getDirection();
        double dropX = piglin.getX() + dropDirection.getStepX() * 0.85D;
        double dropZ = piglin.getZ() + dropDirection.getStepZ() * 0.85D;
        ItemEntity gold = new ItemEntity(level, dropX, piglin.getY() + 0.1D,
                dropZ, new ItemStack(Items.GOLD_INGOT));
        // This is a deliberate barter offer, not an ordinary loot drop. Make the real
        // ItemEntity immediately eligible for the Piglin's vanilla pickup behavior.
        gold.setNoPickUpDelay();
        if (!level.addFreshEntity(gold)) {
            profile.addItem("minecraft:gold_ingot", 1);
            profile.lastAction = "barter deferred: the Nether rejected the gold offer entity";
            return false;
        }
        writeLong(profile, "nether_last_barter", now);
        sites(profile).put(BARTER_ITEM, gold.getUUID().toString());
        profile.lastAction = "offered a real gold ingot to a Piglin for vanilla bartering";
        return true;
    }

    /**
     * Searches entities already registered in this ServerLevel instead of querying its
     * spatial AABB index. The index may briefly omit an entity immediately after addFreshEntity
     * or a cross-section move; the entity manager's loaded-entity iterable remains authoritative.
     * No chunks are loaded by this search.
     */
    public static List<net.minecraft.world.entity.monster.piglin.Piglin> nearbyAdultPiglins(
            ServerLevel level, SmartPlayerEntity npc, double radius) {
        if (level == null || npc == null || radius < 0.0D) return List.of();
        double maximumDistance = radius * radius;
        List<net.minecraft.world.entity.monster.piglin.Piglin> result = new ArrayList<>();
        for (net.minecraft.world.entity.Entity entity : level.getAllEntities()) {
            if (!(entity instanceof net.minecraft.world.entity.monster.piglin.Piglin piglin)
                    || !piglin.isAlive() || piglin.isBaby() || piglin.level() != level) continue;
            if (piglin.distanceToSqr(npc) <= maximumDistance) result.add(piglin);
        }
        return result;
    }

    /** Search volume based on the entity's authoritative coordinates, not cached bounds. */
    public static AABB barterSearchBounds(SmartPlayerEntity npc) {
        if (npc == null) return new AABB(0.0D, 0.0D, 0.0D, 0.0D, 0.0D, 0.0D);
        return new AABB(npc.getX() - 12.0D, npc.getY() - 6.0D, npc.getZ() - 12.0D,
                npc.getX() + 12.0D, npc.getY() + 6.0D, npc.getZ() + 12.0D);
    }

    /** Excludes an NPC's own active barter offer from ordinary ground-item pickup. */
    public static boolean isBarterItem(NpcProfile profile, ItemEntity item) {
        return profile != null && item != null
                && item.getUUID().toString().equals(sites(profile).getOrDefault(BARTER_ITEM, ""));
    }

    private static boolean expeditionReadyNpc(NpcProfile profile) {
        return profile != null && profile.alive
                && NpcDimensionPolicy.sameDimension(profile.homeDimensionId,
                    NpcDimensionPolicy.OVERWORLD)
                && profile.homeBuilt && profile.homeFurnished
                && NpcToolCrafting.canMineObsidian(profile.equippedTool);
    }

    private static boolean shouldReturn(ServerLevel level, NpcProfile profile) {
        if (profile.health <= 8 || profile.hunger <= 15 || profile.usedInventorySlots() >= RETURN_INVENTORY_SLOTS) {
            return true;
        }
        if (profile.countItem("minecraft:netherite_scrap") >= 4
                && profile.countItem("minecraft:gold_ingot") >= 4) return true;
        long started = readLong(profile, STARTED, level.getGameTime());
        return level.getGameTime() - started >= MAX_EXCURSION_TICKS;
    }

    private static void beginExploration(ServerLevel level, SmartPlayerEntity npc,
                                         NpcProfile profile, long now) {
        setState(profile, "exploring");
        writeLong(profile, STARTED, now);
        BlockPos portal = findNearestPortal(level, npc.blockPosition(), 8);
        if (portal != null) writePosition(profile, RETURN_PORTAL, portal);
        writeLong(profile, RETURN_SCAN, now + 100L);
        writeLong(profile, STRUCTURE_NEXT_SCAN, now + 100L);
        profile.lastAction = "entered the Nether through a real portal";
    }

    private static boolean standAtSite(ServerLevel level, SmartPlayerEntity npc, PortalFrame frame) {
        BlockPos work = workPosition(frame);
        if (!level.hasChunkAt(work)) return false;
        if (npc.distanceToSqr(work.getX() + 0.5D, work.getY(), work.getZ() + 0.5D) <= 4.0D) {
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            return true;
        }
        moveTo(npc, work, level.getGameTime(), null, "walking to the portal construction site");
        return false;
    }

    private static boolean walkIntoPortal(SmartPlayerEntity npc, BlockPos portal, long now,
                                          NpcProfile profile) {
        if (npc.level() instanceof ServerLevel level
                && level.getBlockState(portal).is(Blocks.NETHER_PORTAL)) {
            AABB portalBounds = new AABB(portal.getX(), portal.getY(), portal.getZ(),
                    portal.getX() + 1.0D, portal.getY() + 1.0D, portal.getZ() + 1.0D);
            // Distance-to-center alone can stop navigation one full block before contact.
            // Wait until the NPC's actual bounding box intersects the portal block so
            // vanilla entity-inside handling, not this controller, performs dimension travel.
            if (npc.getBoundingBox().intersects(portalBounds)) {
                npc.getNavigation().stop();
                profile.lastAction = "inside the active Nether portal; waiting for vanilla transfer";
                return true;
            }
        }
        moveTo(npc, portal, now, profile, "walking through the active portal");
        return true;
    }

    private static void moveTo(SmartPlayerEntity npc, BlockPos target, long now,
                               NpcProfile profile, String action) {
        var path = npc.getNavigation().getPath();
        if (npc.getNavigation().isDone() || path == null || !target.equals(path.getTarget())) {
            npc.getNavigation().moveTo(target.getX() + 0.5D, target.getY(), target.getZ() + 0.5D, 1.0D);
        }
        if (npc.isNavigationStuck(target, now)) {
            npc.getNavigation().stop();
            npc.resetNavigationProgress();
            if (profile != null) profile.lastAction = "portal route blocked; retrying another approach";
        } else if (profile != null) {
            profile.lastAction = action;
        }
    }

    private static boolean ignitePortal(ServerLevel level, SmartPlayerEntity npc,
                                        NpcProfile profile, PortalFrame frame) {
        if (profile.countItem("minecraft:flint_and_steel") <= 0) {
            setState(profile, "idle");
            profile.lastAction = "crafting or acquiring flint and steel before ignition";
            return false;
        }
        List<BlockPos> interiors = portalInterior(frame);
        int start = (int) readLong(profile, IGNITION, 0L);
        for (int i = start; i < interiors.size(); i++) {
            BlockPos firePosition = interiors.get(i);
            if (!level.hasChunkAt(firePosition) || !level.getBlockState(firePosition).isAir()) continue;
            if (!damageFlintAndSteel(profile, level)) return false;
            level.setBlock(firePosition, Blocks.FIRE.defaultBlockState(), 3);
            writeLong(profile, IGNITION, i + 1L);
            if (portalExists(level, frame)) {
                setState(profile, "entering");
                profile.lastAction = "ignited the obsidian frame and activated a real Nether portal";
                return true;
            }
            if (level.getBlockState(firePosition).is(Blocks.FIRE)) {
                level.setBlock(firePosition, Blocks.AIR.defaultBlockState(), 3);
            }
            return true;
        }
        writeLong(profile, IGNITION, 0L);
        profile.lastAction = "retrying portal ignition from another interior block";
        return true;
    }

    private static boolean damageFlintAndSteel(NpcProfile profile, ServerLevel level) {
        if (profile.richInventory != null) {
            for (int index = 0; index < profile.richInventory.size(); index++) {
                var stored = profile.richInventory.get(index);
                if (stored == null || !stored.isValid()
                        || !"minecraft:flint_and_steel".equals(stored.itemId)) continue;
                ItemStack stack = stored.toItemStack(level.registryAccess());
                if (stack.isEmpty()) continue;
                int damage = stack.getDamageValue() + 1;
                if (damage >= stack.getMaxDamage()) {
                    profile.richInventory.remove(index);
                } else {
                    stack.setDamageValue(damage);
                    stored.damage = damage;
                    stored.stackData = dev.shuterok.smartplayers.data.NpcStoredStack
                            .encodeSingle(stack, level.registryAccess());
                }
                return true;
            }
        }
        if (!profile.takeItem("minecraft:flint_and_steel", 1)) return false;
        ItemStack stack = new ItemStack(Items.FLINT_AND_STEEL);
        stack.setDamageValue(1);
        return profile.addStack(stack) == 1;
    }

    private static PortalFrame findPortalSite(ServerLevel level, BlockPos origin) {
        String dimension = level.dimension().identifier().toString();
        for (int radius = 3; radius <= 14; radius += 2) {
            for (int dx = -radius; dx <= radius; dx += 2) {
                for (int dz = -radius; dz <= radius; dz += 2) {
                    int x = origin.getX() + dx;
                    int z = origin.getZ() + dz;
                    BlockPos probe = new BlockPos(x, origin.getY(), z);
                    if (!level.hasChunkAt(probe)) continue;
                    int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                    for (Direction.Axis axis : new Direction.Axis[]{Direction.Axis.X, Direction.Axis.Z}) {
                        PortalFrame candidate = new PortalFrame(new BlockPos(x, y, z), axis);
                        if (!NpcDimensionPolicy.safePortalFramePosition(dimension,
                                candidate.base().getX() + 1, candidate.base().getZ() + 1)) continue;
                        if (isSafeFrameSite(level, candidate)) return candidate;
                    }
                }
            }
        }
        return null;
    }

    private static boolean isSafeFrameSite(ServerLevel level, PortalFrame frame) {
        BlockPos base = frame.base();
        for (int width = 0; width < 4; width++) {
            BlockPos bottom = frame.axis() == Direction.Axis.X
                    ? base.offset(width, 0, 0) : base.offset(0, 0, width);
            BlockPos floor = bottom.below();
            if (!level.hasChunkAt(floor)
                    || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) return false;
        }
        for (BlockPos position : frameBlocks(frame)) {
            if (!level.hasChunkAt(position) || !level.getWorldBorder().isWithinBounds(position)) return false;
            if (!level.getBlockState(position).isAir()
                    && !level.getBlockState(position).is(Blocks.OBSIDIAN)) return false;
        }
        for (BlockPos position : portalInterior(frame)) {
            if (!level.hasChunkAt(position) || !level.getWorldBorder().isWithinBounds(position)
                    || !level.getBlockState(position).isAir()) return false;
        }
        BlockPos stand = workPosition(frame);
        return level.hasChunkAt(stand) && level.getWorldBorder().isWithinBounds(stand)
                && level.getBlockState(stand).isAir() && level.getBlockState(stand.above()).isAir();
    }

    private static List<BlockPos> frameBlocks(PortalFrame frame) {
        List<BlockPos> result = new ArrayList<>(FRAME_BLOCKS);
        BlockPos base = frame.base();
        for (int width = 1; width <= 2; width++) {
            result.add(frame.axis() == Direction.Axis.X
                    ? base.offset(width, 0, 0) : base.offset(0, 0, width));
            result.add(frame.axis() == Direction.Axis.X
                    ? base.offset(width, 4, 0) : base.offset(0, 4, width));
        }
        for (int height = 1; height <= 3; height++) {
            result.add(base.offset(0, height, 0));
            result.add(frame.axis() == Direction.Axis.X
                    ? base.offset(3, height, 0) : base.offset(0, height, 3));
        }
        return result;
    }

    private static List<BlockPos> portalInterior(PortalFrame frame) {
        List<BlockPos> result = new ArrayList<>(6);
        for (int width = 1; width <= 2; width++) {
            for (int height = 1; height <= 3; height++) {
                result.add(frame.axis() == Direction.Axis.X
                        ? frame.base().offset(width, height, 0)
                        : frame.base().offset(0, height, width));
            }
        }
        return result;
    }

    private static BlockPos portalCenter(PortalFrame frame) {
        return frame.axis() == Direction.Axis.X
                ? frame.base().offset(1, 2, 0)
                : frame.base().offset(0, 2, 1);
    }

    private static BlockPos workPosition(PortalFrame frame) {
        return frame.axis() == Direction.Axis.X
                ? frame.base().offset(1, 1, 2)
                : frame.base().offset(2, 1, 1);
    }

    private static boolean portalExists(ServerLevel level, PortalFrame frame) {
        for (BlockPos position : portalInterior(frame)) {
            if (level.hasChunkAt(position) && level.getBlockState(position).is(Blocks.NETHER_PORTAL)) return true;
        }
        return false;
    }

    private static BlockPos findNearestPortal(ServerLevel level, BlockPos origin, int radius) {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = origin.getX() + dx;
                int z = origin.getZ() + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(
                        level.dimension().identifier().toString(), x, z)) continue;
                BlockPos probe = new BlockPos(x, origin.getY(), z);
                if (!level.hasChunkAt(probe)) continue;
                for (int dy = -12; dy <= 12; dy++) {
                    BlockPos candidate = new BlockPos(x, origin.getY() + dy, z);
                    if (!level.hasChunkAt(candidate)
                            || !level.getBlockState(candidate).is(Blocks.NETHER_PORTAL)) continue;
                    double distance = candidate.distToCenterSqr(
                            origin.getX() + 0.5D, origin.getY(), origin.getZ() + 0.5D);
                    if (distance < bestDistance) {
                        best = candidate;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }

    private static BlockPos netherWaypoint(ServerLevel level, BlockPos origin,
                                           int targetX, int targetY, int targetZ) {
        int nextX = origin.getX() + Integer.signum(targetX - origin.getX())
                * Math.min(4, Math.abs(targetX - origin.getX()));
        int nextZ = origin.getZ() + Integer.signum(targetZ - origin.getZ())
                * Math.min(4, Math.abs(targetZ - origin.getZ()));
        nextX = NpcDimensionPolicy.clampCoordinate(NpcDimensionPolicy.NETHER, nextX);
        nextZ = NpcDimensionPolicy.clampCoordinate(NpcDimensionPolicy.NETHER, nextZ);

        // Score only naturally loaded, safe positions. Prefer routes through less dangerous
        // Nether biomes and away from nearby hostile mobs rather than blindly following a
        // heightmap or a straight line through a lava lake.
        int maxY = level.getMaxY() - 2;
        int minY = level.getMinY() + 1;
        int preferredY = Math.max(minY, Math.min(maxY, origin.getY()));
        BlockPos best = null;
        double bestScore = Double.MAX_VALUE;
        List<net.minecraft.world.entity.Mob> nearbyHostiles = level.getEntitiesOfClass(
                net.minecraft.world.entity.Mob.class,
                new AABB(nextX - 7.0D, preferredY - 27.0D, nextZ - 7.0D,
                        nextX + 8.0D, preferredY + 28.0D, nextZ + 8.0D),
                entity -> entity.isAlive()
                        && entity instanceof net.minecraft.world.entity.monster.Enemy);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int x = nextX + dx;
                int z = nextZ + dz;
                if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, x, z)) continue;
                if (!level.hasChunkAt(new BlockPos(x, origin.getY(), z))) continue;

                for (int delta = 0; delta <= 24; delta++) {
                    int[] candidates = delta == 0
                            ? new int[]{preferredY}
                            : new int[]{preferredY + delta, preferredY - delta};
                    for (int candidateY : candidates) {
                        if (candidateY < minY || candidateY > maxY) continue;
                        BlockPos feet = new BlockPos(x, candidateY, z);
                        if (!safeNetherStandingPosition(level, feet)) continue;

                        String biomeId = level.getBiome(feet).unwrapKey()
                                .map(key -> key.identifier().toString()).orElse("");
                        int nearbyHostileCount = 0;
                        for (net.minecraft.world.entity.Mob hostile : nearbyHostiles) {
                            if (hostile.distanceToSqr(feet.getX() + 0.5D, feet.getY() + 0.5D,
                                    feet.getZ() + 0.5D) <= 36.0D) nearbyHostileCount++;
                        }
                        double horizontalPenalty = (dx * dx + dz * dz) * 4.0D;
                        double heightPenalty = Math.abs(candidateY - targetY) * 0.2D;
                        double biomePenalty = netherBiomeRisk(biomeId);
                        double hostilePenalty = nearbyHostileCount * 16.0D;
                        double score = horizontalPenalty + heightPenalty + biomePenalty + hostilePenalty;
                        if (score < bestScore) {
                            best = feet;
                            bestScore = score;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Larger values make hazardous Nether biomes less attractive for ordinary travel. */
    public static int netherBiomeRisk(String biomeId) {
        String id = biomeId == null ? "" : biomeId.toLowerCase(java.util.Locale.ROOT);
        if (id.endsWith("basalt_deltas")) return 42;
        if (id.endsWith("soul_sand_valley")) return 34;
        if (id.endsWith("crimson_forest")) return 24;
        if (id.endsWith("nether_wastes")) return 10;
        if (id.endsWith("warped_forest")) return 4;
        return 0;
    }

    private static boolean safeNetherStandingPosition(ServerLevel level, BlockPos feet) {
        if (!NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER,
                feet.getX(), feet.getZ()) || !level.getWorldBorder().isWithinBounds(feet)) return false;
        BlockPos head = feet.above();
        BlockPos floor = feet.below();
        if (!level.hasChunkAt(feet) || !level.hasChunkAt(head) || !level.hasChunkAt(floor)) return false;
        var feetState = level.getBlockState(feet);
        var headState = level.getBlockState(head);
        var floorState = level.getBlockState(floor);
        if (!feetState.getCollisionShape(level, feet).isEmpty()
                || !headState.getCollisionShape(level, head).isEmpty()
                || !level.getFluidState(feet).isEmpty() || !level.getFluidState(head).isEmpty()
                || !floorState.isFaceSturdy(level, floor, Direction.UP)
                || !level.getFluidState(floor).isEmpty()
                || floorState.is(Blocks.MAGMA_BLOCK) || floorState.is(Blocks.FIRE)
                || floorState.is(Blocks.SOUL_FIRE)
                || feetState.is(Blocks.FIRE) || feetState.is(Blocks.SOUL_FIRE)) return false;
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = feet.relative(direction);
            if (level.hasChunkAt(neighbor)
                    && (level.getFluidState(neighbor).is(net.minecraft.world.level.material.Fluids.LAVA)
                        || level.getBlockState(neighbor).is(Blocks.LAVA))) return false;
        }
        return true;
    }

    private static PortalFrame decodeFrame(NpcProfile profile) {
        String encoded = sites(profile).getOrDefault(FRAME, "");
        String[] parts = encoded.split("\\|");
        if (parts.length != 4) return null;
        try {
            Direction.Axis axis = "X".equals(parts[3]) ? Direction.Axis.X : Direction.Axis.Z;
            return new PortalFrame(new BlockPos(Integer.parseInt(parts[0]),
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2])), axis);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static void encodeFrame(NpcProfile profile, PortalFrame frame) {
        sites(profile).put(FRAME, frame.base().getX() + "|" + frame.base().getY()
                + "|" + frame.base().getZ() + "|" + frame.axis().name());
    }

    private static void removeFrame(NpcProfile profile) {
        sites(profile).remove(FRAME);
        sites(profile).remove(IGNITION);
    }

    private static String state(NpcProfile profile) {
        return sites(profile).getOrDefault(STATE, "idle");
    }

    private static void setState(NpcProfile profile, String state) {
        sites(profile).put(STATE, state);
    }

    private static Map<String, String> sites(NpcProfile profile) {
        if (profile.structureSites == null) profile.structureSites = new java.util.LinkedHashMap<>();
        return profile.structureSites;
    }

    private static long readLong(NpcProfile profile, String key, long fallback) {
        try {
            return Long.parseLong(sites(profile).getOrDefault(key, Long.toString(fallback)));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static void writeLong(NpcProfile profile, String key, long value) {
        sites(profile).put(key, Long.toString(value));
    }

    private static void writePosition(NpcProfile profile, String key, BlockPos position) {
        if (profile == null || position == null) return;
        sites(profile).put(key, position.getX() + "|" + position.getY() + "|" + position.getZ());
    }

    private static BlockPos readPosition(NpcProfile profile, String key) {
        if (profile == null) return null;
        String[] parts = sites(profile).getOrDefault(key, "").split("\\|");
        if (parts.length != 3) return null;
        try {
            int x = Integer.parseInt(parts[0]);
            int y = Integer.parseInt(parts[1]);
            int z = Integer.parseInt(parts[2]);
            return NpcDimensionPolicy.withinTravelBounds(NpcDimensionPolicy.NETHER, x, z)
                    ? new BlockPos(x, y, z) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static boolean protectsPiglins(NpcProfile profile) {
        return profile != null && "exploring".equals(state(profile));
    }
}
