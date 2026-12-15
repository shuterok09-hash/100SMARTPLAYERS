package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.entity.SmartPlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * Dimension routing and portal-coordinate safety for persistent NPC identities.
 * The End remains a normal Minecraft dimension; Smart Players do not use it.
 */
public final class NpcDimensionPolicy {
    public static final String OVERWORLD = "minecraft:overworld";
    public static final String NETHER = "minecraft:the_nether";
    public static final int NETHER_RETURN_RADIUS = 120;
    public static final int OVERWORLD_PORTAL_RADIUS = NETHER_RETURN_RADIUS * 8;

    private NpcDimensionPolicy() {
    }

    public static boolean isNether(String dimensionId) {
        return NETHER.equals(normalizeDimensionId(dimensionId));
    }

    public static boolean isSupportedDimension(String dimensionId) {
        return OVERWORLD.equals(dimensionId) || NETHER.equals(dimensionId);
    }

    /** The End and custom dimensions are deliberately outside the NPC travel boundary system. */
    public static boolean isTravelBoundaryDimension(String dimensionId) {
        return OVERWORLD.equals(dimensionId) || NETHER.equals(dimensionId);
    }

    /** Unknown and legacy dimension values migrate to the Overworld, never to the End. */
    public static String normalizeDimensionId(String dimensionId) {
        if (OVERWORLD.equals(dimensionId) || NETHER.equals(dimensionId)) return dimensionId;
        return OVERWORLD;
    }

    public static boolean sameDimension(String first, String second) {
        return normalizeDimensionId(first).equals(normalizeDimensionId(second));
    }

    public static int clampCoordinate(String dimensionId, int coordinate) {
        if (isNether(dimensionId)) {
            return Math.max(-NETHER_RETURN_RADIUS, Math.min(NETHER_RETURN_RADIUS, coordinate));
        }
        return Math.max(WorldBoundaryWalls.MIN_TRAVEL_BLOCK,
                Math.min(WorldBoundaryWalls.MAX_TRAVEL_BLOCK, coordinate));
    }

    public static boolean withinTravelBounds(String dimensionId, int x, int z) {
        if (isNether(dimensionId)) {
            return Math.abs((long) x) <= NETHER_RETURN_RADIUS
                    && Math.abs((long) z) <= NETHER_RETURN_RADIUS;
        }
        return x >= WorldBoundaryWalls.MIN_TRAVEL_BLOCK
                && x <= WorldBoundaryWalls.MAX_TRAVEL_BLOCK
                && z >= WorldBoundaryWalls.MIN_TRAVEL_BLOCK
                && z <= WorldBoundaryWalls.MAX_TRAVEL_BLOCK;
    }

    /** Overworld coordinates are limited so their 8:1 Nether destination stays in bounds. */
    public static boolean safePortalFramePosition(String dimensionId, int x, int z) {
        // A 4 x 5 frame with optional corners must fit without its outer obsidian
        // or portal interior crossing the coordinate envelope.
        int frameRadius = isNether(dimensionId)
                ? NETHER_RETURN_RADIUS - 4 : OVERWORLD_PORTAL_RADIUS - 4;
        return Math.abs((long) x) <= frameRadius
                && Math.abs((long) z) <= frameRadius;
    }

    public static int overworldToNether(int coordinate) {
        return Math.floorDiv(coordinate, 8);
    }

    public static int netherToOverworld(int coordinate) {
        long scaled = (long) coordinate * 8L;
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, scaled));
    }

    /** Find an already instantiated vanilla level without loading it. */
    public static ServerLevel resolveLevel(MinecraftServer server, String dimensionId) {
        if (server == null) return null;
        String normalized = normalizeDimensionId(dimensionId);
        for (ServerLevel level : server.getAllLevels()) {
            if (normalized.equals(level.dimension().identifier().toString())) return level;
        }
        return null;
    }

    /** Find the active NPC entity among loaded levels; no chunk is requested or loaded. */
    public static ServerLevel findLiveEntityLevel(MinecraftServer server, String uuid) {
        if (server == null || uuid == null || uuid.isBlank()) return null;
        final UUID entityId;
        try {
            entityId = UUID.fromString(uuid);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(entityId) instanceof SmartPlayerEntity) return level;
        }
        return null;
    }
}
