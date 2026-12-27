package top.xiaotang27.trdm.fare.script;

import java.util.List;

public record ExecutionTrace(List<TraceStep> steps, double finalFare) {

    public ExecutionTrace {
        steps = List.copyOf(steps);
    }
}
