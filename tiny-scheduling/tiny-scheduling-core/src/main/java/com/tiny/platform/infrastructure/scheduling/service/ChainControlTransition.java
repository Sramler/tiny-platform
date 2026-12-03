package com.tiny.platform.infrastructure.scheduling.service;

import java.util.*;

/** Control-node state transitions. No scheduler/worker ownership is inferred from a business status. */
public final class ChainControlTransition {
    private ChainControlTransition() {}
    public enum Action { WAIT, START_CHILD, COMPLETE, FAIL, REQUEST_CHILD_CANCEL, CANCELLED }
    public record ChildObservation(String status, boolean executionExited, Map<String,Object> result) {}
    public record Outcome(Action action, Map<String,Object> result) {}

    /** The caller must atomically persist START_CHILD and the child Run association. */
    public static Outcome child(boolean cancellationRequested, Long childRunId, ChildObservation observation) {
        if (childRunId == null) {
            if (observation != null) throw new IllegalArgumentException("没有子 Run 却提供子链结果");
            return outcome(cancellationRequested ? Action.CANCELLED : Action.START_CHILD);
        }
        if (childRunId <= 0) throw new IllegalArgumentException("子 Run ID 无效");
        if (observation == null) return outcome(Action.WAIT); // Unknown is not completion or permission to resubmit.
        String status = Objects.requireNonNullElse(observation.status(), "UNKNOWN");
        boolean terminal = Set.of("SUCCESS","FAILED","PARTIAL_FAILED","CANCELLED").contains(status);
        if (!terminal || !observation.executionExited())
            return outcome(cancellationRequested ? Action.REQUEST_CHILD_CANCEL : Action.WAIT);
        if (cancellationRequested || "CANCELLED".equals(status)) return outcome(Action.CANCELLED);
        if (!"SUCCESS".equals(status)) return outcome(Action.FAIL);
        return new Outcome(Action.COMPLETE, observation.result() == null ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(observation.result())));
    }
    private static Outcome outcome(Action action) { return new Outcome(action, Map.of()); }
}
