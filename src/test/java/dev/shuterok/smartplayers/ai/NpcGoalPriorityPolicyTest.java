package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcGoalPriorityPolicyTest {
    @Test
    void commonGoalsUseTheSameBaseUrgencyInEveryExecutionMode() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        profile.hunger = 55;

        String[] commonGoals = {
                "food", "construction", "starter_home", "home_furnishing",
                "house_upgrade", "smelting", "crafting", "equipment_work",
                "enchanting", "facility_build", "resource_gather", "explore"
        };

        for (String goal : commonGoals) {
            assertEquals(
                    NpcGoalPriorityPolicy.basePriority(goal, profile),
                    NpcGoalPriorityPolicy.candidate(goal, true, profile).basePriority(),
                    "candidate must use the shared base urgency for " + goal);
        }
    }

    @Test
    void foodUrgencyUsesTheSameHungerThresholdForLiveAndVirtualNpc() {
        NpcProfile urgent = new NpcProfile("urgent", "Urgent", -1, 0, 64, 0);
        urgent.hunger = 20;
        NpcProfile normal = new NpcProfile("normal", "Normal", -1, 0, 64, 0);
        normal.hunger = 21;

        assertEquals(160, NpcGoalPriorityPolicy.candidate("food", true, urgent).basePriority());
        assertEquals(92, NpcGoalPriorityPolicy.candidate("food", true, normal).basePriority());
    }

    @Test
    void unavailableGoalIsExcludedWithoutChangingItsSharedBasePolicy() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);

        NpcDecisionController.Candidate candidate =
                NpcGoalPriorityPolicy.candidate("crafting", false, profile);

        assertEquals("crafting", candidate.id());
        assertEquals(-1, candidate.basePriority());
        assertEquals(70, NpcGoalPriorityPolicy.basePriority("crafting", profile));
    }

    @Test
    void executionSpecificGoalsAreNotAccidentallyAddedToSharedPolicy() {
        assertEquals(-1, NpcGoalPriorityPolicy.basePriority("nether_expedition", null));
        assertEquals(-1, NpcGoalPriorityPolicy.basePriority("stable", null));
    }
}
