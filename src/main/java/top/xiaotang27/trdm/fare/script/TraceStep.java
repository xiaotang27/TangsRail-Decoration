package top.xiaotang27.trdm.fare.script;

public record TraceStep(int index, String nodeId, String type, String detail,
                        double fareBefore, double fareAfter) {
}
