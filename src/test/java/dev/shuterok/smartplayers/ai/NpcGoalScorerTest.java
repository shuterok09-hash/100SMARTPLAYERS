package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcGoalScorerTest {
    @Test
    void professionIsASoftPreferenceRatherThanAJobLock() {
        NpcProfile lumberjack = new NpcProfile("lumber", "Lumber", -1, 0, 64, 0);
        lumberjack.profession = "lumberjack";
        NpcProfile wanderer = new NpcProfile("wanderer", "Wanderer", -1, 0, 64, 0);

        int lumberScore = NpcGoalScorer.score(lumberjack, "resource_gather", 34);
        int wandererScore = NpcGoalScorer.score(wanderer, "resource_gather", 34);

        assertTrue(lumberScore > wandererScore);
        assertEquals(34 + 14, NpcGoalScorer.score(wanderer, "resource_gather", 34));
        assertEquals(160, NpcGoalScorer.score(lumberjack, "food", 160));
    }

    @Test
    void gatheringBecomesMoreImportantWhenTheFirstHomeNeedsWood() {
        NpcProfile empty = new NpcProfile("empty", "Empty", -1, 0, 64, 0);
        NpcProfile supplied = new NpcProfile("supplied", "Supplied", -1, 0, 64, 0);
        supplied.addItem("minecraft:oak_log", 14);

        assertTrue(NpcGoalScorer.score(empty, "resource_gather", 34)
                > NpcGoalScorer.score(supplied, "resource_gather", 34));
        assertTrue(NpcGoalScorer.score(supplied, "starter_home", 94) > 94);
    }

    @Test
    void nearlyFullInventoryStopsGenericGatheringFromDominating() {
        NpcProfile profile = new NpcProfile("loaded", "Loaded", -1, 0, 64, 0);
        for (int i = 0; i < 30; i++) {
            profile.addItem("test:item_" + i, 1);
        }

        int normal = NpcGoalScorer.score(new NpcProfile("normal", "Normal", -1, 0, 64, 0),
                "resource_gather", 34);
        int loaded = NpcGoalScorer.score(profile, "resource_gather", 34);

        assertTrue(loaded < normal);
    }

    @Test
    void builderPrefersConstructionButCanStillChooseAnySurvivalTask() {
        NpcProfile builder = new NpcProfile("builder", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";

        assertTrue(NpcGoalScorer.score(builder, "construction", 100) > 100);
        assertEquals(160, NpcGoalScorer.score(builder, "food", 160));
        assertEquals(34 + 6 + 14, NpcGoalScorer.score(builder, "resource_gather", 34));
    }

    @Test
    void legacyScoreApiPreservesBasePriorityForInvalidInputs() {
        NpcProfile profile = new NpcProfile("npc", "Test", -1, 0, 64, 0);

        assertEquals(42, NpcGoalScorer.score(profile, null, 42));
        assertEquals(42, NpcGoalScorer.score(profile, "", 42));
        assertEquals(-2, NpcGoalScorer.score(profile, "food", -2));
        assertEquals(42, NpcGoalScorer.score(null, "food", 42));
    }
}
