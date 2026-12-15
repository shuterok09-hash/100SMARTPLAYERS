package dev.shuterok.smartplayers.ai;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class NpcActionPipelineTest {
    private static NpcActionExecutor.Result declined(String reason) {
        return NpcActionPipeline.notHandled(reason);
    }

    private static NpcActionExecutor.Result running(String reason) {
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.RUNNING, null, reason);
    }

    @Test
    void executesStagesInDescendingPriorityAndStopsAtFirstOwner() {
        List<String> visited = new ArrayList<>();
        NpcActionPipeline.Execution execution = NpcActionPipeline.execute(
                new NpcActionPipeline.Stage("low", 1, () -> {
                    visited.add("low");
                    return running("low claimed");
                }),
                new NpcActionPipeline.Stage("high", 100, () -> {
                    visited.add("high");
                    return running("high claimed");
                }),
                new NpcActionPipeline.Stage("middle", 50, () -> {
                    visited.add("middle");
                    return running("middle claimed");
                }));

        assertEquals("high", execution.stageId());
        assertTrue(execution.handled());
        assertEquals(1, execution.stagesVisited());
        assertEquals(List.of("high"), visited);
    }

    @Test
    void declinedStageAllowsTheNextEligibleExecutorToClaimTheTick() {
        List<String> visited = new ArrayList<>();
        NpcActionPipeline.Execution execution = NpcActionPipeline.execute(
                new NpcActionPipeline.Stage("combat", 300, () -> {
                    visited.add("combat");
                    return declined("no threat");
                }),
                new NpcActionPipeline.Stage("commands", 200, () -> {
                    visited.add("commands");
                    return declined("no active command");
                }),
                new NpcActionPipeline.Stage("pickup", 100, () -> {
                    visited.add("pickup");
                    return running("approaching dropped item");
                }),
                new NpcActionPipeline.Stage("resource", 10, () -> {
                    visited.add("resource");
                    return running("mining");
                }));

        assertTrue(execution.handled());
        assertEquals("pickup", execution.stageId());
        assertEquals(3, execution.stagesVisited());
        assertEquals(List.of("combat", "commands", "pickup"), visited);
    }

    @Test
    void noClaimedStageProducesAnExplicitNotHandledResult() {
        NpcActionPipeline.Execution execution = NpcActionPipeline.execute(
                new NpcActionPipeline.Stage("first", 10, () -> declined("not ready")),
                new NpcActionPipeline.Stage("second", 5, () -> declined("not feasible")));

        assertFalse(execution.handled());
        assertEquals("", execution.stageId());
        assertEquals(2, execution.stagesVisited());
        assertEquals(NpcActionExecutor.Status.NOT_HANDLED, execution.result().status());
    }

    @Test
    void emptyPipelineIsSafe() {
        NpcActionPipeline.Execution execution = NpcActionPipeline.execute();

        assertFalse(execution.handled());
        assertEquals(0, execution.stagesVisited());
        assertEquals(NpcActionExecutor.Status.NOT_HANDLED, execution.result().status());
    }

    @Test
    void invalidStagesAreRejectedAndNullEntriesAreIgnored() {
        assertThrows(IllegalArgumentException.class,
                () -> new NpcActionPipeline.Stage(" ", 1, () -> declined("invalid")));
        assertThrows(NullPointerException.class,
                () -> new NpcActionPipeline.Stage("missing_action", 1, null));

        NpcActionPipeline.Execution execution = NpcActionPipeline.execute(
                (NpcActionPipeline.Stage) null,
                new NpcActionPipeline.Stage("only", 1, () -> running("claimed")));
        assertEquals("only", execution.stageId());
    }
}
