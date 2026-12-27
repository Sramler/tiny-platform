package com.tiny.platform.workflow.camunda7.pbac;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Proof of the synchronous engine command after the native task PEP. */
public final class AuthorizedWorkflowTask {
    public enum Operation { CLAIM, ASSIGN_CANDIDATE, COMPLETE, RELEASE }

    public record Decision(Operation operation, long actor, Long tenant, String taskId,
                           String instanceId, Map<String, Object> variables) {
        public Decision {
            variables = variables == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
        }
    }

    private static final ThreadLocal<Decision> CURRENT = new ThreadLocal<>();

    private AuthorizedWorkflowTask() {}

    public static Decision current() {
        return CURRENT.get();
    }

    static void execute(Decision decision, Runnable engineCommand) {
        if (CURRENT.get() != null) throw new IllegalStateException("Nested authorized workflow task command");
        CURRENT.set(Objects.requireNonNull(decision));
        try {
            engineCommand.run();
        } finally {
            CURRENT.remove();
        }
    }
}
