package dev.shuterok09.smartplayers.ai;

import dev.shuterok09.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcExplorationPlannerTest {
    @Test
    void ironGoalPrefersAnAreaThatContainsTheNeededOre() {
        NpcProfile miner = new NpcProfile("scout", "Scout", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.homeBuilt = true;
        miner.homeFurnished = true;
        miner.strategicGoal = NpcStrategicPlanner.GOAL_IRON_ARMOR;

        var oreRich = new NpcExplorationPlanner.Survey(
                0, 6, 2, 0, 0, 0, 14, 0, 18, false, true, 0);
        var empty = new NpcExplorationPlanner.Survey(
                0, 0, 0, 0, 0, 0, 8, 0, 18, false, false, 0);

        assertTrue(NpcExplorationPlanner.scoreSurvey(miner, oreRich)
                > NpcExplorationPlanner.scoreSurvey(miner, empty));
    }

    @Test
    void routeLengthThreatsAndBiomeRiskReduceAreaUtility() {
        NpcProfile miner = new NpcProfile("scout", "Scout", -1, 0, 64, 0);
        miner.profession = "miner";
        miner.strategicGoal = NpcStrategicPlanner.GOAL_IRON_ARMOR;

        var safeReachable = new NpcExplorationPlanner.Survey(
                0, 5, 2, 0, 0, 0, 8, 0, 12, false, true, 0);
        var dangerousDistant = new NpcExplorationPlanner.Survey(
                0, 5, 2, 0, 0, 0, 24, 3, 24, false, true, 20);

        assertTrue(NpcExplorationPlanner.scoreSurvey(miner, safeReachable)
                > NpcExplorationPlanner.scoreSurvey(miner, dangerousDistant));
    }

    @Test
    void recentlyVisitedRegionsLoseToEquallyUsefulUnvisitedRegions() {
        NpcProfile wanderer = new NpcProfile("scout", "Scout", -1, 0, 64, 0);
        var fresh = new NpcExplorationPlanner.Survey(
                4, 0, 0, 0, 0, 0, 10, 0, 15, false, true, 0);
        var visited = new NpcExplorationPlanner.Survey(
                4, 0, 0, 0, 0, 0, 10, 0, 15, true, true, 0);

        assertTrue(NpcExplorationPlanner.scoreSurvey(wanderer, fresh)
                > NpcExplorationPlanner.scoreSurvey(wanderer, visited));
    }

    @Test
    void hungryNpcValuesFoodRichAreasMoreHighly() {
        NpcProfile hungry = new NpcProfile("hungry", "Hungry", -1, 0, 64, 0);
        hungry.hunger = 20;
        NpcProfile fed = new NpcProfile("fed", "Fed", -1, 0, 64, 0);
        fed.hunger = 100;
        var foodRich = new NpcExplorationPlanner.Survey(
                0, 0, 0, 0, 6, 0, 10, 0, 15, false, false, 0);
        var barren = new NpcExplorationPlanner.Survey(
                0, 0, 0, 0, 0, 0, 10, 0, 15, false, false, 0);

        assertTrue(NpcExplorationPlanner.scoreSurvey(hungry, foodRich)
                > NpcExplorationPlanner.scoreSurvey(hungry, barren));
        assertTrue(NpcExplorationPlanner.scoreSurvey(fed, foodRich)
                < NpcExplorationPlanner.scoreSurvey(hungry, foodRich));
    }
}
