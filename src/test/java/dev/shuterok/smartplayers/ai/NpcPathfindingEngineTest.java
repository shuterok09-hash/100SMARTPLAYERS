package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcPathfindingEngineTest {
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
    void missingTaskStateDefaultsToIdleButNullProfileIsRejected() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        profile.activeTask = null;

        assertTrue(NpcPathfindingEngine.mayCollectItemsNow(profile));
        assertFalse(NpcPathfindingEngine.mayCollectItemsNow(null));
    }
}
