package dev.shuterok.smartplayers.ai;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NpcVirtualGoalAvailabilityTest {
    @Test
    void virtualSnapshotDefensivelyCopiesCandidatesAndWorksites() {
        var source = new ArrayList<NpcDecisionController.Candidate>();
        source.add(new NpcDecisionController.Candidate("food", 125));
        BlockPos enchanting = new BlockPos(1, 64, 1);
        BlockPos smithy = new BlockPos(2, 64, 2);
        BlockPos furnace = new BlockPos(3, 64, 3);
        BlockPos crafting = new BlockPos(4, 64, 4);

        NpcVirtualGoalAvailability snapshot = new NpcVirtualGoalAvailability(
                false, true, true, false, false, false, false, false,
                true, true, true, true,
                enchanting, smithy, furnace, crafting, source);
        source.add(new NpcDecisionController.Candidate("explore", 1));

        assertEquals(1, snapshot.candidates().size());
        assertEquals(enchanting, snapshot.enchantingWork());
        assertEquals(smithy, snapshot.equipmentWork());
        assertEquals(furnace, snapshot.furnaceWork());
        assertEquals(crafting, snapshot.craftingWork());
        assertThrows(UnsupportedOperationException.class,
                () -> snapshot.candidates().add(new NpcDecisionController.Candidate("build", 20)));
    }

    @Test
    void virtualSnapshotMapsStationWorksitesAndEligibilityByTaskId() {
        BlockPos enchanting = new BlockPos(11, 64, 11);
        BlockPos equipment = new BlockPos(12, 64, 12);
        BlockPos furnace = new BlockPos(13, 64, 13);
        BlockPos crafting = new BlockPos(14, 64, 14);
        NpcVirtualGoalAvailability snapshot = new NpcVirtualGoalAvailability(
                true, true, false, false, false, false, false, false,
                true, true, true, true,
                enchanting, equipment, furnace, crafting, List.of());

        assertEquals(enchanting, snapshot.stationWorksite("enchanting"));
        assertEquals(equipment, snapshot.stationWorksite("equipment_work"));
        assertEquals(furnace, snapshot.stationWorksite("smelting"));
        assertEquals(crafting, snapshot.stationWorksite("crafting"));
        assertNull(snapshot.stationWorksite("resource_gather"));
        assertTrue(snapshot.stationEligible("enchanting"));
        assertTrue(snapshot.stationEligible("equipment_work"));
        assertTrue(snapshot.stationEligible("smelting"));
        assertTrue(snapshot.stationEligible("crafting"));
        assertFalse(snapshot.stationEligible("stable"));
    }

    @Test
    void missingWorldContextHasNoVirtualWorksitesOrGoals() {
        NpcVirtualGoalAvailability snapshot =
                NpcVirtualGoalAvailability.capture(null, null, 100L, true);

        assertFalse(snapshot.chunkLoaded());
        assertFalse(snapshot.atHomeDimension());
        assertFalse(snapshot.needsFood());
        assertFalse(snapshot.needsStarterHome());
        assertFalse(snapshot.needsCrafting());
        assertNull(snapshot.enchantingWork());
        assertNull(snapshot.equipmentWork());
        assertNull(snapshot.furnaceWork());
        assertNull(snapshot.craftingWork());
        assertTrue(snapshot.candidates().isEmpty());
    }

    @Test
    void workstationEligibilityIsNotInventedForUnloadedSnapshots() {
        NpcVirtualGoalAvailability unloaded = new NpcVirtualGoalAvailability(
                false, true, false, false, false, false, false, false,
                false, false, false, false,
                new BlockPos(1, 64, 1), new BlockPos(2, 64, 2),
                new BlockPos(3, 64, 3), new BlockPos(4, 64, 4), List.of());

        assertFalse(unloaded.needsEnchanting());
        assertFalse(unloaded.needsEquipmentWork());
        assertFalse(unloaded.needsSmelting());
        assertFalse(unloaded.needsCrafting());
    }
}
