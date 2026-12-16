package dev.shuterok.smartplayers.ai;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcRangedCombatTest {
    @Test
    void bowAimLeadsATargetMovingAcrossTheShooterLine() {
        Vec3 aim = NpcRangedCombat.predictedAimVector(
                new Vec3(0.0D, 1.6D, 0.0D),
                new Vec3(20.0D, 1.0D, 0.0D),
                new Vec3(0.0D, 0.0D, 0.35D),
                3.0D);

        assertTrue(aim.z > 0.0D,
                "aim point must lead a target moving toward positive Z: " + aim);
        assertTrue(aim.y > -0.6D,
                "ballistic compensation must lift the aim above the raw target offset: " + aim);
    }

    @Test
    void interceptSolverPredictsEarlierHitsOnTargetsMovingTowardTheShooter() {
        double stationaryFlight = NpcRangedCombat.estimateInterceptTicks(
                new Vec3(30.0D, 0.0D, 0.0D), Vec3.ZERO, 3.0D);
        double approachingFlight = NpcRangedCombat.estimateInterceptTicks(
                new Vec3(30.0D, 0.0D, 0.0D),
                new Vec3(-1.0D, 0.0D, 0.0D), 3.0D);

        assertEquals(10.0D, stationaryFlight, 1.0E-6D);
        assertTrue(approachingFlight < stationaryFlight,
                "an approaching target should be intercepted sooner");
        assertEquals(7.5D, approachingFlight, 1.0E-6D);
    }

    @Test
    void ballisticAimCompensatesForArrowDropAtLongRange() {
        Vec3 aim = NpcRangedCombat.predictedAimVector(
                Vec3.ZERO, new Vec3(30.0D, 0.0D, 0.0D), Vec3.ZERO, 3.0D);

        assertEquals(2.5D, aim.y, 1.0E-6D,
                "ten ticks of flight need a gravity compensation of 0.5*g*t^2");
        assertEquals(30.0D, aim.x, 1.0E-6D);
    }

    @Test
    void impossibleInterceptFallsBackToBoundedFiniteAim() {
        double flight = NpcRangedCombat.estimateInterceptTicks(
                new Vec3(30.0D, 0.0D, 0.0D),
                new Vec3(4.0D, 0.0D, 0.0D), 3.0D);
        Vec3 aim = NpcRangedCombat.predictedAimVector(
                Vec3.ZERO, new Vec3(30.0D, 0.0D, 0.0D),
                new Vec3(4.0D, 0.0D, 0.0D), 3.0D);

        assertTrue(Double.isFinite(flight) && flight > 0.0D && flight <= 18.0D);
        assertTrue(Double.isFinite(aim.x) && Double.isFinite(aim.y) && Double.isFinite(aim.z));
    }
}
