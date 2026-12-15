package dev.shuterok.smartplayers.ai;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NpcCombatEvaluatorTest {
    @Test
    void passiveMobInRiverDoesNotInterruptDryLandWork() {
        assertEquals(NpcCombatEvaluator.Decision.IGNORE,
                NpcCombatEvaluator.assess(60.0D, 40.0D, 1.0D,
                        false, 16.0D, true, false));
    }

    @Test
    void evenAnAdjacentPassiveRiverMobDoesNotInterruptWork() {
        assertEquals(NpcCombatEvaluator.Decision.IGNORE,
                NpcCombatEvaluator.assess(60.0D, 40.0D, 1.0D,
                        false, 2.0D, true, false));
    }

    @Test
    void directAttackFromWaterStillReceivesACombatDecision() {
        assertEquals(NpcCombatEvaluator.Decision.FIGHT,
                NpcCombatEvaluator.assess(60.0D, 40.0D, 1.0D,
                        true, 2.0D, true, false));
    }

    @Test
    void directThreatFromStrongerEnemyCausesRetreat() {
        assertEquals(NpcCombatEvaluator.Decision.RETREAT,
                NpcCombatEvaluator.assess(40.0D, 70.0D, 0.9D,
                        true, 4.0D, false, false));
    }

    @Test
    void criticalHealthCausesRetreatEvenAgainstWeakerEnemy() {
        assertEquals(NpcCombatEvaluator.Decision.RETREAT,
                NpcCombatEvaluator.assess(60.0D, 20.0D, 0.2D,
                        true, 2.0D, false, false));
    }

    @Test
    void safeCloseFightIsAllowed() {
        assertEquals(NpcCombatEvaluator.Decision.FIGHT,
                NpcCombatEvaluator.assess(60.0D, 40.0D, 0.9D,
                        false, 3.0D, false, false));
    }

    @Test
    void distantPassiveMobDoesNotPullNpcAwayFromItsTask() {
        assertEquals(NpcCombatEvaluator.Decision.IGNORE,
                NpcCombatEvaluator.assess(60.0D, 30.0D, 1.0D,
                        false, 100.0D, false, false));
    }
}
