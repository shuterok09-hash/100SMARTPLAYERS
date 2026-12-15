package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcPathfindingEngineTest {
    @Test
    void routePreviewReportsReachableWorksiteAndFiniteAStarCost() {
        var step = new NpcPathfindingEngine.RouteStep(
                new net.minecraft.core.BlockPos(1, 64, 0),
                NpcPathfindingEngine.Action.JUMP, null);
        var preview = new NpcPathfindingEngine.RoutePreview(
                step, new net.minecraft.core.BlockPos(4, 66, 0), 5.35D, 18);

        assertEquals(step, preview.firstStep());
        assertEquals(new net.minecraft.core.BlockPos(4, 66, 0), preview.worksite());
        assertEquals(5.35D, preview.totalCost());
        assertEquals(18, preview.expandedNodes());
    }

    @Test
    void routePreviewRejectsMissingWorksiteOrInvalidCost() {
        var step = new NpcPathfindingEngine.RouteStep(
                new net.minecraft.core.BlockPos(1, 64, 0),
                NpcPathfindingEngine.Action.WALK, null);

        assertThrows(IllegalArgumentException.class,
                () -> new NpcPathfindingEngine.RoutePreview(step, null, 1.0D, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new NpcPathfindingEngine.RoutePreview(step,
                        new net.minecraft.core.BlockPos(1, 64, 0), Double.NaN, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new NpcPathfindingEngine.RoutePreview(step,
                        new net.minecraft.core.BlockPos(1, 64, 0), 1.0D, -1));
    }

    @Test
    void routePreviewResultDistinguishesBlockedFromDeferredSearches() {
        var blocked = new NpcPathfindingEngine.RoutePreviewResult(null, false);
        var deferred = new NpcPathfindingEngine.RoutePreviewResult(null, true);
        var step = new NpcPathfindingEngine.RouteStep(
                new net.minecraft.core.BlockPos(1, 64, 0),
                NpcPathfindingEngine.Action.WALK, null);
        var route = new NpcPathfindingEngine.RoutePreview(
                step, new net.minecraft.core.BlockPos(1, 64, 0), 1.0D, 3);
        var reachable = new NpcPathfindingEngine.RoutePreviewResult(route, false);

        assertFalse(blocked.reachable());
        assertFalse(blocked.deferred());
        assertFalse(deferred.reachable());
        assertTrue(deferred.deferred());
        assertTrue(reachable.reachable());
        assertFalse(reachable.deferred());
        assertThrows(IllegalArgumentException.class,
                () -> new NpcPathfindingEngine.RoutePreviewResult(route, true));
    }

    @Test
    void groundItemsDoNotInterruptAnActiveResourceOrConstructionTask() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);

        profile.activeTask = "resource_gather";
        assertFalse(NpcPathfindingEngine.mayCollectItemsNow(profile));

        profile.activeTask = "construction";
        assertFalse(NpcPathfindingEngine.mayCollectItemsNow(profile));

        profile.hunger = 60;
        assertTrue(NpcPathfindingEngine.mayCollectItemsNow(profile),
                "critical food shortage must override ordinary work");

        profile.hunger = 100;
        profile.activeTask = "pickup";
        assertTrue(NpcPathfindingEngine.mayCollectItemsNow(profile));

        profile.activeTask = "idle";
        assertTrue(NpcPathfindingEngine.mayCollectItemsNow(profile));
    }

    @Test
    void farmerFoodReserveCanInterruptResourceWorkForEmergencyGroundPickup() {
        NpcProfile profile = new NpcProfile("farmer", "Farmer", -1, 0, 64, 0);
        profile.profession = "farmer";
        profile.activeTask = "resource_gather";
        profile.hunger = 70;
        profile.addItem("minecraft:bread", 3);

        assertTrue(NpcPathfindingEngine.mayCollectItemsNow(profile),
                "farmer must be allowed to pick up emergency food before its four-item reserve is met");

        profile.addItem("minecraft:bread", 1);
        assertFalse(NpcPathfindingEngine.mayCollectItemsNow(profile),
                "pickup must stop interrupting resource work after the farmer reserve is met");
    }

    @Test
    void missingTaskStateDefaultsToIdleButNullProfileIsRejected() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        profile.activeTask = null;

        assertTrue(NpcPathfindingEngine.mayCollectItemsNow(profile));
        assertFalse(NpcPathfindingEngine.mayCollectItemsNow(null));
    }
}
