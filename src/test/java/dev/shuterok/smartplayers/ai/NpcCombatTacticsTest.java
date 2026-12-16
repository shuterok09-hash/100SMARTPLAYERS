package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcCombatTacticsTest {
    @Test
    void preferredRangedDistanceIsStableAndDerivedFromPersonalRiskTolerance() {
        NpcProfile npc = new NpcProfile("archer-01", "Archer", -1, 0, 64, 0);
        int risk = NpcIndividualStrategy.traits(npc).riskTolerance();
        double expected = 7.0D + (100 - risk) * 0.06D;

        assertEquals(expected, NpcCombatTactics.preferredRangedDistance(npc), 1.0E-6D);
        assertEquals(expected, NpcCombatTactics.preferredRangedDistance(npc), 1.0E-6D);
        assertTrue(expected >= 7.0D && expected <= 13.0D);
    }

    @Test
    void woundedOrHungryArcherKeepsMoreDistanceThanItsHealthySelf() {
        NpcProfile npc = new NpcProfile("cautious-archer", "Archer", -1, 0, 64, 0);
        npc.health = 20;
        npc.hunger = 100;
        double healthyRange = NpcCombatTactics.preferredRangedDistance(npc);

        npc.health = 10;
        double woundedRange = NpcCombatTactics.preferredRangedDistance(npc);
        assertEquals(healthyRange + 2.5D, woundedRange, 1.0E-6D);

        npc.health = 20;
        npc.hunger = 20;
        assertEquals(healthyRange + 1.0D, NpcCombatTactics.preferredRangedDistance(npc), 1.0E-6D);
    }

    @Test
    void personalRetreatThresholdChangesWithRiskAndSurvivalState() {
        NpcProfile cautious = new NpcProfile("cautious-retreat", "Cautious", -1, 0, 64, 0);
        NpcProfile bold = new NpcProfile("bold-retreat", "Bold", -1, 0, 64, 0);

        int cautiousThreshold = NpcCombatTactics.retreatHealthThreshold(cautious);
        int boldThreshold = NpcCombatTactics.retreatHealthThreshold(bold);
        assertTrue(cautiousThreshold >= 5 && cautiousThreshold <= 12);
        assertTrue(boldThreshold >= 5 && boldThreshold <= 12);

        cautious.health = cautiousThreshold;
        bold.health = boldThreshold + 1;
        assertTrue(NpcCombatTactics.shouldRetreat(cautious));
        assertFalse(NpcCombatTactics.shouldRetreat(bold));

        cautious.hunger = 15;
        assertTrue(NpcCombatTactics.retreatHealthThreshold(cautious) >= cautiousThreshold,
                "starving NPC should become at least as cautious as its well-fed self");
    }

    @Test
    void flankSideIsPersonalStableAndIndependentOfGroupMembership() {
        NpcProfile first = new NpcProfile("archer-alpha", "Alpha", 2, 0, 64, 0);
        NpcProfile second = new NpcProfile(
                "11111111-1111-1111-1111-111111111111", "Beta", 2, 0, 64, 0);
        int firstSign = NpcCombatTactics.initialFlankSign(first);
        int secondSign = NpcCombatTactics.initialFlankSign(second);

        assertEquals(firstSign, NpcCombatTactics.initialFlankSign(first));
        assertEquals(NpcIndividualStrategy.traits(first).explorationDrive() >= 50 ? 1 : -1,
                firstSign);
        assertNotEquals(firstSign, secondSign,
                "two identities in the same social group must be able to choose different flanks");
        assertNotEquals(NpcCombatTactics.preferredRangedDistance(first),
                NpcCombatTactics.preferredRangedDistance(second),
                "ranged distance must come from the individual profile, not group membership");
        assertNotEquals(0, firstSign);
    }
}
