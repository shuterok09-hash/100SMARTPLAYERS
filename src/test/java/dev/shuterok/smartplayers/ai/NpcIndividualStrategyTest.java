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
}
