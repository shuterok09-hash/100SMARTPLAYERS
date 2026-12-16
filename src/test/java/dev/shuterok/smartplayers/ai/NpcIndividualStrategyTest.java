package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcIndividualStrategyTest {
    @Test
    void traitsAreStableForOneIdentityAndDifferAcrossIndividuals() {
        NpcProfile first = new NpcProfile("npc-one", "One", -1, 0, 64, 0);
        NpcProfile same = new NpcProfile("npc-one", "Renamed", 17, 100, 70, 100);
        NpcProfile second = new NpcProfile("npc-two", "Two", 17, 100, 70, 100);

        assertEquals(NpcIndividualStrategy.traits(first), NpcIndividualStrategy.traits(same));
        assertNotEquals(NpcIndividualStrategy.traits(first), NpcIndividualStrategy.traits(second));
    }

    @Test
    void affiliationsDoNotChangeAnIndividualsDecisionTraits() {
        NpcProfile solo = new NpcProfile("same-identity", "Solo", -1, 0, 64, 0);
        NpcProfile affiliated = new NpcProfile("same-identity", "Affiliated", 4, 20, 64, 20);
        affiliated.clanId = "clan-a";

        assertEquals(NpcIndividualStrategy.traits(solo), NpcIndividualStrategy.traits(affiliated));
        assertEquals(NpcIndividualStrategy.focus(solo), NpcIndividualStrategy.focus(affiliated));
    }

    @Test
    void survivalFocusOverridesSettlementAndExploration() {
        NpcProfile npc = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        assertEquals(NpcIndividualStrategy.Focus.SETTLEMENT, NpcIndividualStrategy.focus(npc));

        npc.hunger = 10;
        assertEquals(NpcIndividualStrategy.Focus.SURVIVAL, NpcIndividualStrategy.focus(npc));
        assertTrue(NpcIndividualStrategy.adjustTaskPriority(npc, "food", 90) > 90);
    }

    @Test
    void aFullInventoryChangesThePersonalFocus() {
        NpcProfile npc = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        npc.homeBuilt = true;
        npc.homeFurnished = true;
        for (int i = 0; i < 31; i++) npc.addItem("test:item_" + i, 1);

        assertEquals(NpcIndividualStrategy.Focus.STOCKPILE, NpcIndividualStrategy.focus(npc));
        assertTrue(NpcIndividualStrategy.adjustTaskPriority(npc, "resource_gather", 50) < 50);
    }

    @Test
    void lowHealthMakesNetherExpeditionsLessAttractive() {
        NpcProfile ready = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        ready.health = 20;
        ready.hunger = 100;
        ready.addItem("minecraft:bread", 8);

        NpcProfile injured = new NpcProfile("npc", "Test", -1, 0, 64, 0);
        injured.health = 6;
        injured.hunger = 20;

        assertTrue(NpcIndividualStrategy.adjustTaskPriority(ready, "nether_expedition", 100)
                > NpcIndividualStrategy.adjustTaskPriority(injured, "nether_expedition", 100));
    }

    @Test
    void dangerPenaltyScalesWithEachIndividualsRiskTolerance() {
        NpcProfile cautious = null;
        NpcProfile bold = null;
        for (int i = 0; i < 10_000 && (cautious == null || bold == null); i++) {
            NpcProfile candidate = new NpcProfile("personality-" + i, "NPC", -1, 0, 64, 0);
            int risk = NpcIndividualStrategy.traits(candidate).riskTolerance();
            if (risk < 10) cautious = candidate;
            if (risk > 90) bold = candidate;
        }

        assertNotNull(cautious);
        assertNotNull(bold);
        assertTrue(NpcIndividualStrategy.dangerPenalty(cautious, 2)
                > NpcIndividualStrategy.dangerPenalty(bold, 2));
    }

    @Test
    void oneHundredNpcsInOneClanKeepDistinctPersonalStrategies() {
        java.util.Set<NpcIndividualStrategy.Traits> distinctTraits = new java.util.HashSet<>();
        java.util.List<NpcProfile> population = new java.util.ArrayList<>();

        for (int i = 0; i < 100; i++) {
            NpcProfile npc = new NpcProfile("server-npc-" + i, "NPC " + i,
                    i % 4, 0, 64, 0);
            npc.clanId = "one-shared-clan";
            population.add(npc);
            distinctTraits.add(NpcIndividualStrategy.traits(npc));
        }

        assertTrue(distinctTraits.size() >= 95,
                "same-clan NPCs were given too few distinct personal profiles");

        NpcProfile starving = population.get(0);
        starving.hunger = 5;
        NpcProfile stockpiling = population.get(1);
        stockpiling.homeBuilt = true;
        stockpiling.homeFurnished = true;
        for (int i = 0; i < 31; i++) {
            stockpiling.addItem("test:stock_" + i, 1);
        }

        assertEquals(NpcIndividualStrategy.Focus.SURVIVAL,
                NpcIndividualStrategy.focus(starving));
        assertEquals(NpcIndividualStrategy.Focus.STOCKPILE,
                NpcIndividualStrategy.focus(stockpiling));
        assertEquals(NpcIndividualStrategy.Focus.SETTLEMENT,
                NpcIndividualStrategy.focus(population.get(2)));
    }

    @Test
    void failedTaskHistoryIsOwnedByOnlyOneNpcProfile() {
        NpcProfile first = new NpcProfile("same-personality", "First", -1, 0, 64, 0);
        NpcProfile second = new NpcProfile("same-personality", "Second", -1, 0, 64, 0);

        first.activeTask = "construction";
        NpcTaskPlanner.fail(first, 100L);

        assertEquals(1, first.taskFailures.get("construction"));
        assertTrue(second.taskFailures.isEmpty());
        assertTrue(second.taskCooldowns.isEmpty());
    }
}
