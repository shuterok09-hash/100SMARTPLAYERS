package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcCombatAttackTimingTest {
    @Test
    void frontalShieldClosesAttackWindowButAFlankOpensIt() {
        NpcProfile profile = new NpcProfile("shield-breaker", "ShieldBreaker", -1, 0, 64, 0);

        int blocked = NpcCombatAttackTiming.attackWindowScore(profile,
                false, true, true, false, 20);
        int flank = NpcCombatAttackTiming.attackWindowScore(profile,
                false, true, false, false, 20);

        assertTrue(blocked < 43, "a frontal shield must suppress a wasteful strike");
        assertTrue(flank >= 43, "the same shield facing away should expose an attack window");
    }

    @Test
    void opponentSwingTemporarilyClosesWindowAndAnOpeningRestoresIt() {
        NpcProfile profile = new NpcProfile("patient-fighter", "Patient", -1, 0, 64, 0);

        int duringSwing = NpcCombatAttackTiming.attackWindowScore(profile,
                false, false, true, true, 20);
        int afterSwing = NpcCombatAttackTiming.attackWindowScore(profile,
                false, false, true, false, 20);

        assertTrue(duringSwing < afterSwing);
        assertTrue(afterSwing >= 43);
    }

    @Test
    void boldAndCautiousPersonalitiesHaveDifferentTradeThresholds() {
        NpcProfile cautious = new NpcProfile("cautious-duelist", "Cautious", -1, 0, 64, 0);
        NpcProfile bold = new NpcProfile("bold-duelist", "Bold", -1, 0, 64, 0);

        int cautiousScore = NpcCombatAttackTiming.attackWindowScore(
                cautious, false, false, true, true, 20);
        int boldScore = NpcCombatAttackTiming.attackWindowScore(
                bold, false, false, true, true, 20);

        assertNotEquals(cautiousScore, boldScore,
                "attack timing should derive from stable individual risk traits");
    }

    @Test
    void activeShieldAlwaysSuppressesTheNpcOwnMeleeSwing() {
        NpcProfile profile = new NpcProfile("shield-user", "ShieldUser", -1, 0, 64, 0);
        int score = NpcCombatAttackTiming.attackWindowScore(profile,
                true, false, false, false, 3);
        assertTrue(score < 43);
    }
}
