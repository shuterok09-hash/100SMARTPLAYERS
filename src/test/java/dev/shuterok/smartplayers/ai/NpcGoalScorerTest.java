package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcGoalScorerTest {
    @Test
    void professionIsASoftPreferenceRatherThanAJobLock() {
        NpcProfile lumberjack = new NpcProfile("same-person", "Lumber", -1, 0, 64, 0);
        lumberjack.profession = "lumberjack";
        NpcProfile wanderer = new NpcProfile("same-person", "Wanderer", -1, 0, 64, 0);

        int lumberScore = NpcGoalScorer.score(lumberjack, "resource_gather", 34);
        int wandererScore = NpcGoalScorer.score(wanderer, "resource_gather", 34);

        assertEquals(16, lumberScore - wandererScore);
        assertEquals(160, NpcGoalScorer.score(wanderer, "food", 160));
        assertEquals(160, NpcGoalScorer.score(lumberjack, "food", 160));
    }

    @Test
    void gatheringBecomesMoreImportantWhenTheFirstHomeNeedsWood() {
        NpcProfile empty = new NpcProfile("same-person", "Empty", -1, 0, 64, 0);
        NpcProfile supplied = new NpcProfile("same-person", "Supplied", -1, 0, 64, 0);
        supplied.addItem("minecraft:oak_log", 14);

        assertEquals(22, NpcGoalScorer.score(empty, "resource_gather", 34)
                - NpcGoalScorer.score(supplied, "resource_gather", 34));
        assertTrue(NpcGoalScorer.score(supplied, "starter_home", 94) > 94);
    }

    @Test
    void nearlyFullInventoryStopsGenericGatheringFromDominating() {
        NpcProfile normal = new NpcProfile("same-person", "Normal", -1, 0, 64, 0);
        NpcProfile loaded = new NpcProfile("same-person", "Loaded", -1, 0, 64, 0);
        for (int i = 0; i < 30; i++) loaded.addItem("test:item_" + i, 1);

        int normalScore = NpcGoalScorer.score(normal, "resource_gather", 34);
        int loadedScore = NpcGoalScorer.score(loaded, "resource_gather", 34);

        assertEquals(24, normalScore - loadedScore);
    }

    @Test
    void builderPrefersConstructionButCanStillChooseAnySurvivalTask() {
        NpcProfile builder = new NpcProfile("same-person", "Builder", -1, 0, 64, 0);
        builder.profession = "builder";
        NpcProfile wanderer = new NpcProfile("same-person", "Wanderer", -1, 0, 64, 0);

        assertEquals(14, NpcGoalScorer.score(builder, "construction", 100)
                - NpcGoalScorer.score(wanderer, "construction", 100));
        assertEquals(160, NpcGoalScorer.score(builder, "food", 160));
        assertEquals(6, NpcGoalScorer.score(builder, "resource_gather", 34)
                - NpcGoalScorer.score(wanderer, "resource_gather", 34));
    }

    @Test
    void farmersPreferScheduledFarmWorkWithoutTurningItIntoAHardJobLock() {
        NpcProfile farmer = new NpcProfile("farmer-profile", "Farmer", -1, 0, 64, 0);
        farmer.profession = "farmer";
        NpcProfile miner = new NpcProfile("miner-profile", "Miner", -1, 0, 64, 0);
        miner.profession = "miner";

        farmer.homeBuilt = true;
        farmer.homeFurnished = true;
        farmer.strategicGoal = NpcStrategicPlanner.GOAL_IRON_ARMOR;
        int farmerScore = NpcGoalScorer.score(farmer, "farm_work", 68);
        int minerScore = NpcGoalScorer.score(miner, "farm_work", 68);
        assertEquals(30, farmerScore - minerScore);
        assertTrue(farmerScore > NpcGoalScorer.score(
                farmer, "strategic_progression", 78),
                "a due farm cycle should not be permanently starved by the long-term armour goal");

        // A meaningful resource objective and emergency food still win; the profession
        // preference must not lock a farmer into repetitive tilling.
        assertTrue(NpcGoalScorer.score(farmer, "resource_gather", 110) > farmerScore);
        assertTrue(NpcGoalScorer.score(farmer, "food", 140) > farmerScore);
    }

    @Test
    void wholeTreeHarvestSessionKeepsTheGatheringTaskCommitted() {
        NpcProfile ordinary = new NpcProfile("tree-session", "Tree", -1, 0, 64, 0);
        NpcProfile committed = new NpcProfile("tree-session", "Tree", -1, 0, 64, 0);
        committed.treeHarvestActive = true;

        int gatherBefore = NpcGoalScorer.score(ordinary, "resource_gather", 30);
        int gatherDuring = NpcGoalScorer.score(committed, "resource_gather", 30);
        int progressionBefore = NpcGoalScorer.score(ordinary, "strategic_progression", 30);
        int progressionDuring = NpcGoalScorer.score(committed, "strategic_progression", 30);

        assertEquals(105, gatherDuring - gatherBefore);
        assertEquals(105, progressionDuring - progressionBefore);
    }

    @Test
    void emergencyNeedsCanStillInterruptAWholeTreeHarvest() {
        NpcProfile starvingWithoutSession = new NpcProfile("tree-session", "Tree", -1, 0, 64, 0);
        NpcProfile starvingWithSession = new NpcProfile("tree-session", "Tree", -1, 0, 64, 0);
        starvingWithSession.treeHarvestActive = true;
        starvingWithoutSession.hunger = 30;
        starvingWithSession.hunger = 30;

        assertEquals(NpcGoalScorer.score(starvingWithoutSession, "resource_gather", 30),
                NpcGoalScorer.score(starvingWithSession, "resource_gather", 30));

        NpcProfile healthyWithoutSession = new NpcProfile("tree-session", "Tree", -1, 0, 64, 0);
        NpcProfile healthyWithSession = new NpcProfile("tree-session", "Tree", -1, 0, 64, 0);
        healthyWithSession.treeHarvestActive = true;
        assertEquals(105, NpcGoalScorer.score(healthyWithSession, "resource_gather", 30)
                - NpcGoalScorer.score(healthyWithoutSession, "resource_gather", 30));
    }

    @Test
    void personalExplorationTemperamentCreatesDifferentPriorities() {
        NpcProfile first = new NpcProfile("explorer-a", "A", -1, 0, 64, 0);
        NpcProfile second = new NpcProfile("explorer-b", "B", -1, 0, 64, 0);

        assertNotEquals(NpcGoalScorer.score(first, "explore", 20),
                NpcGoalScorer.score(second, "explore", 20));
    }
}
