package dev.shuterok.smartplayers.ai;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NpcActionExecutorTest {
    @Test
    void actionContractTracksDeadlineAndArrivalPolicy() {
        NpcActionExecutor.ActionContract contract = new NpcActionExecutor.ActionContract(
                "crafting", new BlockPos(12, 64, -8), 100L, 220L, 4.0D, 1.0D);

        assertEquals("crafting", contract.goalId());
        assertEquals(new BlockPos(12, 64, -8), contract.worksite());
        assertEquals(100L, contract.issuedAt());
        assertEquals(220L, contract.deadlineAt());
        assertEquals(4.0D, contract.arrivalDistanceSquared());
        assertEquals(1.0D, contract.speed());
        assertFalse(contract.expired(219L));
        assertTrue(contract.expired(220L));
    }

    @Test
    void actionContractRejectsInvalidGoalsAndTargets() {
        assertThrows(IllegalArgumentException.class, () -> new NpcActionExecutor.ActionContract(
                " ", new BlockPos(0, 64, 0), 0L, 10L, 4.0D, 1.0D));
        assertThrows(IllegalArgumentException.class, () -> new NpcActionExecutor.ActionContract(
                "crafting", null, 0L, 10L, 4.0D, 1.0D));
    }

    @Test
    void actionContractRejectsInvalidDeadlinesAndMovementParameters() {
        assertThrows(IllegalArgumentException.class, () -> new NpcActionExecutor.ActionContract(
                "crafting", new BlockPos(0, 64, 0), 20L, 10L, 4.0D, 1.0D));
        assertThrows(IllegalArgumentException.class, () -> new NpcActionExecutor.ActionContract(
                "crafting", new BlockPos(0, 64, 0), 0L, 10L, -1.0D, 1.0D));
        assertThrows(IllegalArgumentException.class, () -> new NpcActionExecutor.ActionContract(
                "crafting", new BlockPos(0, 64, 0), 0L, 10L, 4.0D, 0.0D));
    }

    @Test
    void actionResultOnlyClaimsGoalsOwnedByTheExecutor() {
        NpcActionExecutor.Result handled = new NpcActionExecutor.Result(
                NpcActionExecutor.Status.RUNNING, null, "travelling");
        NpcActionExecutor.Result notHandled = new NpcActionExecutor.Result(
                NpcActionExecutor.Status.NOT_HANDLED, null, "another executor owns this goal");

        assertTrue(handled.handled());
        assertFalse(notHandled.handled());
    }
}
