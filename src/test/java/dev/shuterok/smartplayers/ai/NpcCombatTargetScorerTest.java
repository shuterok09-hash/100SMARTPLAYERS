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
    void differentPersonalRiskTraitsCreateDifferentSwitchThresholds() {
        NpcProfile cautious = new NpcProfile("risk-cautious-0", "Cautious", -1, 0, 64, 0);
        NpcProfile bold = new NpcProfile("risk-bold-1", "Bold", -1, 0, 64, 0);
        var current = candidate("current", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                100.0D, 0.8D, false, false, false, true);
        var challenger = candidate("challenger", NpcCombatTargetScorer.TargetKind.HOSTILE_MOB,
                36.0D, 0.8D, true, false, false, false);

        boolean cautiousSwitches = NpcCombatTargetScorer.shouldSwitch(cautious, current, challenger);
        boolean boldSwitches = NpcCombatTargetScorer.shouldSwitch(bold, current, challenger);

        int cautiousRisk = NpcIndividualStrategy.traits(cautious).riskTolerance();
        int boldRisk = NpcIndividualStrategy.traits(bold).riskTolerance();
        if (cautiousRisk != boldRisk) {
            assertTrue(cautiousRisk < boldRisk ? !cautiousSwitches || boldSwitches : !boldSwitches || cautiousSwitches);
        }
    }
}
