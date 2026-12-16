package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NpcCombatTargetScorerTest {
    private static NpcCombatTargetScorer.Candidate<String> candidate(
            String id, NpcCombatTargetScorer.TargetKind kind, double distance,
            double health, boolean visible, boolean attacking, boolean engaged, boolean current) {
        return new NpcCombatTargetScorer.Candidate<>(id, id, kind, distance, health,
                visible, attacking, engaged, current);
    }

    @Test
    void directAttackerOutranksANearerUnengagedOpponent() {
        NpcProfile npc = new NpcProfile("target-picker", "Picker", -1, 0, 64, 0);
        var nearby = candidate("nearby", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                9.0D, 1.0D, true, false, false, false);
        var attacker = candidate("attacker", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                144.0D, 1.0D, true, true, false, false);

        var selected = NpcCombatTargetScorer.selectBest(npc, List.of(nearby, attacker));

        assertNotNull(selected);
        assertEquals("attacker", selected.id());
    }

    @Test
    void distantPassiveHostileDoesNotPreemptAnUnrelatedObjective() {
        NpcProfile npc = new NpcProfile("objective-first", "ObjectiveFirst", -1, 0, 64, 0);
        var farPassive = candidate("far-passive", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                225.0D, 1.0D, true, false, false, false);
        var closeVisible = candidate("close-visible", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                36.0D, 1.0D, true, false, false, false);

        var selected = NpcCombatTargetScorer.selectBestImmediateThreat(
                npc, List.of(farPassive, closeVisible));

        assertNotNull(selected);
        assertEquals("close-visible", selected.id());
        assertNull(NpcCombatTargetScorer.selectBestImmediateThreat(npc, List.of(farPassive)),
                "a far passive hostile should not pull an idle NPC into combat");
    }

    @Test
    void directAttackerRemainsUrgentEvenWhenBeyondPassiveAcquisitionRadius() {
        NpcProfile npc = new NpcProfile("ranged-threat", "RangedThreat", -1, 0, 64, 0);
        var distantAttacker = candidate("attacker", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                256.0D, 1.0D, true, true, false, false);

        var selected = NpcCombatTargetScorer.selectBestImmediateThreat(npc, List.of(distantAttacker));

        assertNotNull(selected);
        assertEquals("attacker", selected.id());
    }

    @Test
    void closeCreeperIsTreatedAsMoreDangerousThanAnOrdinaryZombie() {
        int closeCreeper = NpcCombatTargetScorer.threatRating("creeper", 25.0D, false);
        int distantCreeper = NpcCombatTargetScorer.threatRating("creeper", 400.0D, false);
        int zombie = NpcCombatTargetScorer.threatRating("zombie", 25.0D, false);

        assertTrue(closeCreeper > distantCreeper);
        assertTrue(closeCreeper > zombie);
        assertTrue(NpcCombatTargetScorer.threatRating("warden", 400.0D, false) > zombie);
        assertTrue(NpcCombatTargetScorer.threatRating("skeleton", 25.0D, true)
                > NpcCombatTargetScorer.threatRating("skeleton", 25.0D, false));
    }

    @Test
    void targetScoringUsesIntrinsicThreatRating() {
        NpcProfile npc = new NpcProfile("danger-priority", "DangerPriority", -1, 0, 64, 0);
        var zombie = new NpcCombatTargetScorer.Candidate<>("zombie", "zombie",
                NpcCombatTargetScorer.TargetKind.HOSTILE_MOB, 49.0D, 1.0D,
                true, false, false, false,
                NpcCombatTargetScorer.threatRating("zombie", 49.0D, false));
        var creeper = new NpcCombatTargetScorer.Candidate<>("creeper", "creeper",
                NpcCombatTargetScorer.TargetKind.HOSTILE_MOB, 64.0D, 1.0D,
                true, false, false, false,
                NpcCombatTargetScorer.threatRating("creeper", 64.0D, false));

        assertEquals("creeper", NpcCombatTargetScorer.selectBest(npc, List.of(zombie, creeper)).id());
    }

    @Test
    void targetAlreadyFightingSomeoneElseIsNotStolen() {
        NpcProfile npc = new NpcProfile("no-steal", "NoSteal", -1, 0, 64, 0);
        var occupied = candidate("busy", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                4.0D, 0.2D, true, false, true, false);
        var free = candidate("free", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                16.0D, 0.9D, true, false, false, false);

        var selected = NpcCombatTargetScorer.selectBest(npc, List.of(occupied, free));

        assertNotNull(selected);
        assertEquals("free", selected.id());
    }

    @Test
    void currentTargetIsKeptWhenScoresAreClose() {
        NpcProfile npc = new NpcProfile("steady", "Steady", -1, 0, 64, 0);
        var current = candidate("current", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                36.0D, 1.0D, true, false, false, true);
        var challenger = candidate("challenger", NpcCombatTargetScorer.TargetKind.HOSTILE_PLAYER,
                25.0D, 1.0D, true, false, false, false);

        assertFalse(NpcCombatTargetScorer.shouldSwitch(npc, current, challenger));
    }

    @Test
    void immediateAttackerCanInterruptTargetHysteresis() {
        NpcProfile npc = new NpcProfile("interrupt", "Interrupt", -1, 0, 64, 0);
        var current = candidate("current", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                16.0D, 1.0D, true, false, false, true);
        var attacker = candidate("attacker", NpcCombatTargetScorer.TargetKind.HOSTILE_NPC,
                100.0D, 1.0D, true, true, false, false);

        assertTrue(NpcCombatTargetScorer.shouldSwitch(npc, current, attacker));
    }

    @Test
    void weakenedVisibleOpponentGetsAFinishingPriority() {
        NpcProfile npc = new NpcProfile("finish", "Finish", -1, 0, 64, 0);
        var weakened = candidate("weakened", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                64.0D, 0.15D, true, false, false, false);
        var healthy = candidate("healthy", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                64.0D, 1.0D, true, false, false, false);

        assertTrue(NpcCombatTargetScorer.score(npc, weakened)
                > NpcCombatTargetScorer.score(npc, healthy));
    }

    @Test
    void cautiousIdentitiesRequireALargerTargetSwitchAdvantage() {
        NpcProfile cautious = null;
        NpcProfile bold = null;
        for (int i = 0; i < 10_000 && (cautious == null || bold == null); i++) {
            NpcProfile candidate = new NpcProfile("combat-risk-" + i, "Candidate", -1, 0, 64, 0);
            int risk = NpcIndividualStrategy.traits(candidate).riskTolerance();
            if (risk <= 10 && cautious == null) cautious = candidate;
            if (risk >= 90 && bold == null) bold = candidate;
        }

        assertNotNull(cautious, "test could not find a cautious identity");
        assertNotNull(bold, "test could not find a bold identity");
        assertTrue(NpcCombatTargetScorer.switchMargin(cautious)
                        > NpcCombatTargetScorer.switchMargin(bold),
                "cautious NPCs should need a larger advantage before changing opponents");
    }
}
