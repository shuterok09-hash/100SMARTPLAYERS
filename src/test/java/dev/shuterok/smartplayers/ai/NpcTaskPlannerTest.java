package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcTaskPlannerTest {
    private static NpcTaskPlanner.Candidate task(String id, int priority) {
        return new NpcTaskPlanner.Candidate(id, priority);
    }

    @Test
    void keepsCurrentObjectiveUntilAnotherTaskIsMeaningfullyMoreUrgent() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("gather", NpcTaskPlanner.select(profile, 100,
                task("gather", 55), task("build", 45)));
        long started = profile.activeTaskSince;

        assertEquals("gather", NpcTaskPlanner.select(profile, 120,
                task("gather", 55), task("build", 70)));
        assertEquals(started, profile.activeTaskSince);

        assertEquals("eat", NpcTaskPlanner.select(profile, 121,
                task("gather", 55), task("eat", 100)));
        assertEquals(2, profile.taskSwitches);
    }

    @Test
    void urgentConstructionCanInterruptLowPriorityFurnishing() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("home_furnishing", NpcTaskPlanner.select(profile, 10,
                task("home_furnishing", 74), task("resource_gather", 34)));
        assertEquals("construction", NpcTaskPlanner.select(profile, 11,
                task("home_furnishing", 74), task("construction", 100), task("resource_gather", 34)));
    }

    @Test
    void urgentSurvivalNeedsInterruptLongerTermConstruction() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("construction", NpcTaskPlanner.select(profile, 1,
                task("construction", 105), task("food", -1)));
        assertEquals("food", NpcTaskPlanner.select(profile, 2,
                task("construction", 105), task("food", 125)));
    }

    @Test
    void urgentFoodNeedInterruptsResourceGatheringAndExploration() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("resource_gather", NpcTaskPlanner.select(profile, 1,
                task("resource_gather", 34), task("explore", 1), task("food", -1)));
        assertEquals("food", NpcTaskPlanner.select(profile, 2,
                task("resource_gather", 34), task("explore", 1), task("food", 92)));
    }

    @Test
    void invalidObjectivesAreReplacedAndFailedOnesReceiveBackoff() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("build", NpcTaskPlanner.select(profile, 100, task("build", 70)));
        NpcTaskPlanner.fail(profile, 110);

        assertEquals("gather", NpcTaskPlanner.select(profile, 111,
                task("build", 70), task("gather", 45)));
        assertEquals("build", NpcTaskPlanner.select(profile, 151,
                task("build", 70), task("gather", 45)));
    }

    @Test
    void repeatedFailureMakesAComparableAlternativeWinAfterCooldown() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("build", NpcTaskPlanner.select(profile, 1, task("build", 70)));
        NpcTaskPlanner.fail(profile, 1);

        // The build cooldown expires at tick 41. Its persisted failure streak then
        // lowers its score enough for the almost-equivalent alternative to win.
        assertEquals("gather", NpcTaskPlanner.select(profile, 41,
                task("build", 70), task("gather", 68)));
    }

    @Test
    void taskTimeoutBacksOffUnlessWorkProgressRenewsTheWatchdog() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("build", NpcTaskPlanner.select(profile, 100,
                task("build", 70), task("gather", 45)));
        NpcTaskPlanner.renew(profile, 1_000, 1_200);
        assertEquals("build", NpcTaskPlanner.select(profile, 2_000,
                task("build", 70), task("gather", 45)));
        assertEquals("gather", NpcTaskPlanner.select(profile, 2_201,
                task("build", 70), task("gather", 45)));
    }

    @Test
    void completionClearsFailureStreakAndAllowsImmediateRetry() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals("mine", NpcTaskPlanner.select(profile, 1, task("mine", 60)));
        NpcTaskPlanner.fail(profile, 2);
        assertEquals(1, profile.taskFailures.get("mine"));

        NpcTaskPlanner.activate(profile, "trade", 3);
        NpcTaskPlanner.complete(profile);
        assertEquals("idle", profile.activeTask);
        assertFalse(profile.taskFailures.containsKey("trade"));
    }
}
