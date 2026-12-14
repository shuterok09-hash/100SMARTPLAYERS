package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import dev.shuterok.smartplayers.data.SmartPlayersSavedData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcResourceLedgerTest {
    @Test
    void npcsInTheSameBiomeRegionShareFiniteWoodAndOtherRegionsDoNot() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile first = new NpcProfile("a", "A", -1, 10, 64, 10);
        first.biomeId = "minecraft:forest";
        NpcProfile neighbor = new NpcProfile("b", "B", -1, 30, 64, 20);
        neighbor.biomeId = "minecraft:forest";

        for (int i = 0; i < 8; i++) {
            assertTrue(NpcResourceLedger.harvest(data, first, "wood", 8, 100));
        }
        assertFalse(NpcResourceLedger.harvest(data, neighbor, "wood", 1, 101));
        assertEquals(0, NpcResourceLedger.available(data, neighbor, "wood", 101));

        neighbor.x = 80;
        assertTrue(NpcResourceLedger.harvest(data, neighbor, "wood", 1, 101));
    }

    @Test
    void depletedResourcesRegrowGraduallyAndRespectBiomeAvailability() {
        SmartPlayersSavedData data = new SmartPlayersSavedData();
        NpcProfile profile = new NpcProfile("a", "A", -1, 0, 64, 0);
        profile.biomeId = "minecraft:desert";

        for (int i = 0; i < 5; i++) {
            assertTrue(NpcResourceLedger.harvest(data, profile, "food", 2, 100));
        }
        assertFalse(NpcResourceLedger.harvest(data, profile, "food", 1, 101));
        assertTrue(NpcResourceLedger.harvest(data, profile, "food", 1, 6_100));
        assertFalse(NpcResourceLedger.harvest(data, profile, "wool", 1, 6_100));
    }
}
