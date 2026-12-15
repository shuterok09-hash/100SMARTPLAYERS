package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcDecisionControllerTest {
    @Test
    void ranksGoalsAndExplainsTheProfessionAndMaterialModifiers() {
        NpcProfile profile = new NpcProfile("lumber", "Lumber", -1, 0, 64, 0);
        profile.profession = "lumberjack";

        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 100,
                new NpcDecisionController.Candidate("resource_gather", 34),
                new NpcDecisionController.Candidate("explore", 1));

        assertEquals("resource_gather", decision.taskId());
        assertEquals(64, decision.score());
        assertTrue(decision.reason().contains("profession lumberjack preference +16"));
        assertTrue(decision.reason().contains("14 logs still needed for the first home +14"));
        assertEquals("resource_gather", decision.rankedGoals().getFirst().id());
    }

    @Test
    void keepsCurrentGoalUntilAnAlternativeClearsTheSwitchMargin() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.decide(profile, 100,
                new NpcDecisionController.Candidate("gather", 55),
                new NpcDecisionController.Candidate("build", 45));

        NpcDecisionController.Decision kept = NpcDecisionController.decide(profile, 120,
                new NpcDecisionController.Candidate("gather", 55),
                new NpcDecisionController.Candidate("build", 70));

        assertEquals("gather", kept.taskId());
        assertTrue(kept.reason().contains("kept the current goal"));
        assertEquals(100L, profile.activeTaskSince);

        NpcDecisionController.Decision switched = NpcDecisionController.decide(profile, 121,
                new NpcDecisionController.Candidate("gather", 55),
                new NpcDecisionController.Candidate("food", 100));

        assertEquals("food", switched.taskId());
        assertEquals(2, profile.taskSwitches);
    }

    @Test
    void failedGoalIsFilteredByItsRetryCooldown() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcTaskPlanner.activate(profile, "blocked_build", 100);
        NpcTaskPlanner.fail(profile, 101);

        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 102,
                new NpcDecisionController.Candidate("blocked_build", 100),
                new NpcDecisionController.Candidate("explore", 10));

        assertEquals("explore", decision.taskId());
        assertFalse(decision.rankedGoals().stream()
                .anyMatch(goal -> "blocked_build".equals(goal.id())));
    }

    @Test
    void decisionSnapshotDoesNotChangeWhenProfileInventoryMutates() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionContext snapshot = NpcDecisionContext.capture(profile, 100);
        int scoreBefore = NpcGoalScorer.evaluate(snapshot, "resource_gather", 34).score();

        profile.addItem("minecraft:oak_log", 14);
        int scoreFromOldSnapshot = NpcGoalScorer.evaluate(snapshot, "resource_gather", 34).score();
        int scoreFromNewSnapshot = NpcGoalScorer.evaluate(
                NpcDecisionContext.capture(profile, 101), "resource_gather", 34).score();

        assertEquals(scoreBefore, scoreFromOldSnapshot);
        assertTrue(scoreFromNewSnapshot < scoreFromOldSnapshot);
    }

    @Test
    void unavailableGoalsNeverEnterTheRanking() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 1,
                new NpcDecisionController.Candidate("unavailable", -1),
                new NpcDecisionController.Candidate("explore", 1));

        assertEquals("explore", decision.taskId());
        assertEquals(1, decision.rankedGoals().size());
    }

    @Test
    void fullInventoryMakesGatheringUnavailableEvenIfCallerOffersIt() {
        NpcProfile profile = new NpcProfile("full", "Full", -1, 0, 64, 0);
        for (int i = 0; i < NpcProfile.INVENTORY_SLOTS; i++) {
            profile.addItem("test:item_" + i, 64);
        }

        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 1,
                new NpcDecisionController.Candidate("resource_gather", 100),
                new NpcDecisionController.Candidate("explore", 1));

        assertEquals("explore", decision.taskId());
        assertFalse(decision.rankedGoals().stream()
                .anyMatch(goal -> "resource_gather".equals(goal.id())));
    }

    @Test
    void missingProfileReturnsAnIdleDecision() {
        NpcDecisionController.Decision decision = NpcDecisionController.decide(null, 1,
                new NpcDecisionController.Candidate("explore", 1));

        assertEquals("idle", decision.taskId());
        assertTrue(decision.rankedGoals().isEmpty());
    }
}
