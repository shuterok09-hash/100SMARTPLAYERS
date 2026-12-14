package dev.shuterok.smartplayers.sim;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcActivityFreedomTest {
    @Test
    void allAssignedPlayStylesRemainValidPreferences() {
        for (String style : new String[] {
                "lumberjack", "miner", "farmer", "hunter", "builder", "trader"
        }) {
            assertTrue(NpcProfile.isProfession(style), style);
        }
    }

    @Test
    void oldOrUnknownPlayStyleDoesNotPreventAProfileFromSurviving() {
        NpcProfile profile = new NpcProfile("npc-returning", "Returning", -1, 0, 64, 0);
        profile.profession = "wanderer";
        profile.addItem("minecraft:oak_log", 9);
        profile.hunger = 30;

        assertFalse(NpcProfile.isProfession(profile.profession));
        assertEquals(9, profile.totalLogs());
        assertTrue(profile.alive);
        assertEquals(30, profile.hunger);
    }
}
