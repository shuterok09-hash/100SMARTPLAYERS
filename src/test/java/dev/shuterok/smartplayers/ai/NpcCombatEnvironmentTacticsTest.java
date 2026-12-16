package dev.shuterok.smartplayers.ai;

import dev.shuterok.smartplayers.data.NpcProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcCombatEnvironmentTacticsTest {
    @Test
    void woundedCautiousNpcValuesCornerCoverAgainstRangedThreat() {
        NpcProfile cautious = new NpcProfile("careful-cover", "Careful", -1, 0, 64, 0);
        cautious.health = 8;
        NpcCombatEnvironmentTactics.Candidate corner = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.CORNER_RETREAT, 0, 5.0D, 6.0D, 12, true);
        NpcCombatEnvironmentTactics.Candidate exposedFlank = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.FLANK, 0, 4.0D, 6.0D, 10, true);

        double coverScore = NpcCombatEnvironmentTactics.scoreCandidate(
                cautious, corner, false, true, false);
        double flankScore = NpcCombatEnvironmentTactics.scoreCandidate(
                cautious, exposedFlank, false, true, false);

        assertTrue(coverScore > flankScore);
    }

    @Test
    void archerPrefersReachableHighGroundOverLevelGround() {
        NpcProfile archer = new NpcProfile("high-ground-archer", "Archer", -1, 0, 64, 0);
        NpcCombatEnvironmentTactics.Candidate high = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.HIGH_GROUND, 3, 5.0D, 8.0D, 12, true);
        NpcCombatEnvironmentTactics.Candidate level = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.COVER, 0, 5.0D, 8.0D, 12, true);

        assertTrue(NpcCombatEnvironmentTactics.scoreCandidate(
                        archer, high, true, false, false)
                > NpcCombatEnvironmentTactics.scoreCandidate(
                        archer, level, true, false, false));
    }

    @Test
    void opponentShieldMakesFlankingBetterThanCoveringInFront() {
        NpcProfile fighter = new NpcProfile("shield-flanker", "Flanker", -1, 0, 64, 0);
        NpcCombatEnvironmentTactics.Candidate flank = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.FLANK, 0, 5.0D, 4.0D, 10, true);
        NpcCombatEnvironmentTactics.Candidate cover = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.COVER, 0, 5.0D, 4.0D, 10, true);

        assertTrue(NpcCombatEnvironmentTactics.scoreCandidate(
                        fighter, flank, false, false, true)
                > NpcCombatEnvironmentTactics.scoreCandidate(
                        fighter, cover, false, false, true));
    }

    @Test
    void archerPrefersAPlayablePeekOverRemainingFullyHidden() {
        NpcProfile archer = new NpcProfile("corner-peeker", "Corner Peeker", -1, 0, 64, 0);
        NpcCombatEnvironmentTactics.Candidate peek = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.PEEK, 0, 4.0D, 8.0D, 8, true);
        NpcCombatEnvironmentTactics.Candidate exposedFlank = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.FLANK, 0, 4.0D, 8.0D, 8, true);
        assertTrue(NpcCombatEnvironmentTactics.scoreCandidate(
                        archer, peek, true, true, false)
                > NpcCombatEnvironmentTactics.scoreCandidate(
                        archer, exposedFlank, true, true, false));
    }

    @Test
    void unreachableOrInvalidPositionIsNeverRecommended() {
        NpcProfile profile = new NpcProfile("path-conscious", "Path", -1, 0, 64, 0);
        NpcCombatEnvironmentTactics.Candidate unreachable = new NpcCombatEnvironmentTactics.Candidate(
                NpcCombatEnvironmentTactics.Maneuver.HIGH_GROUND, 5, 3.0D, 5.0D, 4, false);
        assertTrue(NpcCombatEnvironmentTactics.scoreCandidate(
                profile, unreachable, true, false, false) < 0.0D);
    }
}
