package dev.shuterok.smartplayers.ai;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NpcLiveGoalAvailabilityTest {
    @Test
    void stationWorksitesAndEligibilityAreMappedByGoalId() {
        BlockPos stable = new BlockPos(1, 64, 1);
        BlockPos crafting = new BlockPos(2, 64, 2);
        BlockPos furnace = new BlockPos(3, 64, 3);
        BlockPos smithy = new BlockPos(4, 64, 4);
        BlockPos enchanting = new BlockPos(5, 64, 5);

        NpcLiveGoalAvailability snapshot = new NpcLiveGoalAvailability(
                true, false, false, false, false, false,
                true, true, true, true, true, true,
                enchanting, smithy, furnace, crafting, stable, List.of());

        assertEquals(stable, snapshot.stationWorksite("stable"));
        assertEquals(crafting, snapshot.stationWorksite("crafting"));
        assertEquals(furnace, snapshot.stationWorksite("smelting"));
        assertEquals(smithy, snapshot.stationWorksite("equipment_work"));
        assertEquals(enchanting, snapshot.stationWorksite("enchanting"));
        assertNull(snapshot.stationWorksite("resource_gather"));

        assertTrue(snapshot.stationEligible("stable"));
        assertTrue(snapshot.stationEligible("crafting"));
        assertTrue(snapshot.stationEligible("smelting"));
        assertTrue(snapshot.stationEligible("equipment_work"));
        assertTrue(snapshot.stationEligible("enchanting"));
        assertFalse(snapshot.stationEligible("food"));
    }

    @Test
    void candidateListIsImmutableAndDefensivelyCopied() {
        var source = new java.util.ArrayList<NpcDecisionController.Candidate>();
        source.add(new NpcDecisionController.Candidate("food", 80));

        NpcLiveGoalAvailability snapshot = new NpcLiveGoalAvailability(
                false, true, false, false, false, false,
                false, false, false, false, false, true,
                null, null, null, null, null, source);
        source.add(new NpcDecisionController.Candidate("explore", 1));

        assertEquals(1, snapshot.candidates().size());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.candidates().add(new NpcDecisionController.Candidate("build", 20)));
    }

    @Test
    void missingLiveWorldContextProducesNoFeasibleGoals() {
        NpcLiveGoalAvailability snapshot = NpcLiveGoalAvailability.capture(null, null, 0L);

        assertFalse(snapshot.atHomeDimension());
        assertFalse(snapshot.needsFood());
        assertFalse(snapshot.inventoryHasRoom());
        assertTrue(snapshot.candidates().isEmpty());
        assertNull(snapshot.stationWorksite("crafting"));
    }
}
