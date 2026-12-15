package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcDecisionTraceTest {
    @Test
    void recordsSelectedGoalScoreExplanationAndRankedAlternatives() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 42,
                new NpcDecisionController.Candidate("resource_gather", 34),
                new NpcDecisionController.Candidate("explore", 1));

        assertTrue(NpcDecisionTrace.record(profile, decision, 42));
        assertEquals(decision.taskId(), profile.lastDecisionTask);
        assertEquals(decision.score(), profile.lastDecisionScore);
        assertEquals(decision.reason(), profile.lastDecisionReason);
        assertTrue(profile.lastDecisionRanking.contains("resource_gather="));
        assertTrue(profile.lastDecisionRanking.contains("explore="));
        assertEquals(42L, profile.lastDecisionTick);
    }

    @Test
    void identicalDecisionTraceDoesNotDirtyProfileAgain() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 42,
                new NpcDecisionController.Candidate("food", 92),
                new NpcDecisionController.Candidate("explore", 1));

        assertTrue(NpcDecisionTrace.record(profile, decision, 42));
        long firstTick = profile.lastDecisionTick;
        assertFalse(NpcDecisionTrace.record(profile, decision, 99));
        assertEquals(firstTick, profile.lastDecisionTick);
    }

    @Test
    void changedGoalOrScoreRefreshesDecisionTrace() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.Decision first = NpcDecisionController.decide(profile, 10,
                new NpcDecisionController.Candidate("resource_gather", 34));
        assertTrue(NpcDecisionTrace.record(profile, first, 10));

        NpcDecisionController.Decision second = NpcDecisionController.decide(profile, 20,
                new NpcDecisionController.Candidate("food", 160));
        assertTrue(NpcDecisionTrace.record(profile, second, 20));
        assertEquals("food", profile.lastDecisionTask);
        assertEquals(20L, profile.lastDecisionTick);
        assertNotEquals(first.reason(), profile.lastDecisionReason);
    }

    @Test
    void diagnosticSummaryIncludesGoalScoreReasonAndAlternatives() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 42,
                new NpcDecisionController.Candidate("resource_gather", 34),
                new NpcDecisionController.Candidate("explore", 1));
        NpcDecisionTrace.record(profile, decision, 42);

        String summary = NpcDecisionTrace.describe(profile);
        assertTrue(summary.contains("last decision: resource_gather"));
        assertTrue(summary.contains("score " + decision.score()));
        assertTrue(summary.contains(decision.reason()));
        assertTrue(summary.contains("resource_gather="));
        assertTrue(summary.contains("explore="));
    }

    @Test
    void unrecordedProfileHasHelpfulDiagnosticSummary() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);

        assertEquals("last decision: not recorded", NpcDecisionTrace.describe(profile));
        assertEquals("last decision: unavailable", NpcDecisionTrace.describe(null));
    }

    @Test
    void traceSurvivesProfileJsonRoundTripAndLegacyProfilesDefaultSafely() {
        com.google.gson.Gson gson = new com.google.gson.Gson();
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        NpcDecisionController.Decision decision = NpcDecisionController.decide(profile, 42,
                new NpcDecisionController.Candidate("resource_gather", 34),
                new NpcDecisionController.Candidate("explore", 1));
        NpcDecisionTrace.record(profile, decision, 42);

        NpcProfile restored = gson.fromJson(gson.toJson(profile), NpcProfile.class);
        assertEquals(profile.lastDecisionTask, restored.lastDecisionTask);
        assertEquals(profile.lastDecisionScore, restored.lastDecisionScore);
        assertEquals(profile.lastDecisionReason, restored.lastDecisionReason);
        assertEquals(profile.lastDecisionRanking, restored.lastDecisionRanking);
        assertEquals(profile.lastDecisionTick, restored.lastDecisionTick);

        NpcProfile legacy = gson.fromJson(
                "{\"uuid\":\"legacy\",\"name\":\"Legacy\",\"profession\":\"wanderer\"}",
                NpcProfile.class);
        assertEquals("idle", legacy.lastDecisionTask);
        assertEquals("", legacy.lastDecisionReason);
        assertEquals("", legacy.lastDecisionRanking);
        assertEquals(0L, legacy.lastDecisionTick);
        assertEquals("last decision: not recorded", NpcDecisionTrace.describe(legacy));
    }

    @Test
    void missingDecisionContextDoesNotMutateProfile() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);

        assertFalse(NpcDecisionTrace.record(null, null, 1));
        assertEquals("idle", profile.lastDecisionTask);
        assertEquals("", profile.lastDecisionReason);
        assertEquals("", profile.lastDecisionRanking);
        assertEquals(0L, profile.lastDecisionTick);
    }
}
