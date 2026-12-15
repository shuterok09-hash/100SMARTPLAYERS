package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcVirtualBuildingTest {
    @Test
    void offScreenShelterPlanConsumesLogsAndPersistsPlacementCoordinates() {
        NpcProfile profile = new NpcProfile("npc-builder", "Builder", -1, 123, 72, -45);
        profile.addItem("minecraft:oak_log", 14);

        assertTrue(NpcHouseBuilder.planNextVirtual(profile));
        assertTrue(profile.homeBuilt);
        assertTrue(profile.virtualHomePending);
        assertEquals(0, profile.totalLogs());
        assertEquals(123, profile.homeX);
        assertEquals(71, profile.homeY);
        assertEquals(-45, profile.homeZ);
    }

    @Test
    void offScreenShelterPlanAcceptsHyphaeAsTimber() {
        NpcProfile profile = new NpcProfile("npc-builder", "Builder", -1, 10, 64, 10);
        profile.addItem("minecraft:crimson_hyphae", 14);

        assertTrue(NpcHouseBuilder.planNextVirtual(profile));
        assertEquals(0, profile.totalLogs());
    }

    @Test
    void offScreenShelterPlanRequiresRealInventoryMaterials() {
        NpcProfile profile = new NpcProfile("npc-builder", "Builder", -1, 10, 64, 10);
        profile.addItem("minecraft:oak_log", 13);

        assertFalse(NpcHouseBuilder.planNextVirtual(profile));
        assertFalse(profile.homeBuilt);
        assertFalse(profile.virtualHomePending);
        assertEquals(13, profile.totalLogs());
    }
}
