package dev.shuterok.smartplayers.data;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlacedBlockRewardTrackingTest {
    @Test
    void placedBlocksAreMarkedAndConsumedOnlyOnce() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        BlockPos position = new BlockPos(12, 64, -8);

        data.trackPlacedRewardBlock("minecraft:overworld", position);

        assertTrue(data.consumePlacedRewardBlock("minecraft:overworld", position));
        assertFalse(data.consumePlacedRewardBlock("minecraft:overworld", position));
    }

    @Test
    void placementMarkersAreDimensionSpecific() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        BlockPos position = new BlockPos(12, 64, -8);
        data.trackPlacedRewardBlock("minecraft:overworld", position);

        assertFalse(data.consumePlacedRewardBlock("minecraft:the_nether", position));
        assertTrue(data.consumePlacedRewardBlock("minecraft:overworld", position));
    }

    @Test
    void placementMarkersSurviveSavedDataRoundTrip() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        BlockPos position = new BlockPos(-31, 72, 408);
        data.trackPlacedRewardBlock("minecraft:overworld", position);

        var encoded = SmartPlayersSavedData.CODEC.encodeStart(
                com.mojang.serialization.JsonOps.INSTANCE, data).getOrThrow();
        SmartPlayersSavedData loaded = SmartPlayersSavedData.CODEC.parse(
                com.mojang.serialization.JsonOps.INSTANCE, encoded).getOrThrow();

        assertTrue(loaded.consumePlacedRewardBlock("minecraft:overworld", position));
        assertFalse(loaded.consumePlacedRewardBlock("minecraft:overworld", position));
    }

    @Test
    void oldSaveWithoutPlacementMarkersLoadsWithAnEmptyMarkerSet() {
        String legacySnapshot = "{\\"profiles\\":{},\\"wallets\\":{},\\"auction\\":{},"
                + "\\"clans\\":{},\\"playerClans\\":{},\\"pendingPlayerInvites\\":{},"
                + "\\"relationships\\":{},\\"clanRelations\\":{},"
                + "\\"nextListingId\\":1,\\"populationCreated\\":false}";
        SmartPlayersSavedData loaded = SmartPlayersSavedData.CODEC.parse(
                com.mojang.serialization.JsonOps.INSTANCE,
                new com.google.gson.JsonPrimitive(legacySnapshot)).getOrThrow();

        assertFalse(loaded.consumePlacedRewardBlock(
                "minecraft:overworld", new BlockPos(0, 64, 0)));
    }
}
