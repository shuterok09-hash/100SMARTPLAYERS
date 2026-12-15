package dev.shuterok.smartplayers.ai;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Stable priority pipeline for live actions.
 *
 * Each stage either declines the current context (NOT_HANDLED) or takes ownership
 * of the tick. A single owner prevents two independent executors from moving the
 * same NPC in the same server tick.
 */
public final class NpcActionPipeline {
    @FunctionalInterface
    public interface StageAction {
        NpcActionExecutor.Result execute();
    }

    public record Stage(String id, int priority, StageAction action) {
        public Stage {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("Pipeline stage id must not be blank");
            }
            Objects.requireNonNull(action, "Pipeline action must not be null");
        }
    }

    public record Execution(String stageId, NpcActionExecutor.Result result, int stagesVisited) {
        public Execution {
            stageId = stageId == null ? "" : stageId;
            result = result == null
                    ? new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED, null,
                            "no pipeline stage handled the current context")
                    : result;
            if (stagesVisited < 0) throw new IllegalArgumentException("Visited stage count cannot be negative");
        }

        public boolean handled() {
            return result.handled();
        }
    }

    private NpcActionPipeline() {
    }

    public static Execution execute(Stage... stages) {
        if (stages == null || stages.length == 0) {
            return new Execution("", notHandled("pipeline has no stages"), 0);
        }

        List<Stage> ordered = Arrays.stream(stages)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(Stage::priority).reversed())
                .toList();

        int visited = 0;
        for (Stage stage : ordered) {
            visited++;
            NpcActionExecutor.Result result = Objects.requireNonNull(
                    stage.action().execute(), "Pipeline stage " + stage.id() + " returned null");
            if (result.handled()) {
                return new Execution(stage.id(), result, visited);
            }
        }

        return new Execution("", notHandled("no pipeline stage claimed the current tick"), visited);
    }

    public static NpcActionExecutor.Result notHandled(String reason) {
        return new NpcActionExecutor.Result(NpcActionExecutor.Status.NOT_HANDLED, null, reason);
    }
}
