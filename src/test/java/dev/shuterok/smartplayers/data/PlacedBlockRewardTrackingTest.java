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
}
