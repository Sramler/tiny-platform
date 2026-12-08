package com.tiny.platform.infrastructure.export.core;

import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Status;
import com.tiny.platform.infrastructure.export.core.DemoUsageDocument.Transition;
import java.util.Objects;

/** Called only while holding the authorized document lock and its owning transaction. */
@FunctionalInterface
public interface DemoUsageApprovalWorkflow {
    record Command(Long tenantId, long documentId, long actorId, String instanceId,
                   Transition transition, String reason, String documentName) {
        public Command(Long tenantId, long documentId, long actorId, String instanceId,
                       Transition transition, String reason) {
            this(tenantId, documentId, actorId, instanceId, transition, reason, null);
        }
    }

    record Result(String instanceId, Status status, boolean lifecycle) {
        public Result(String instanceId, Status status) {
            this(instanceId, status, false);
        }

        public Result {
            if (instanceId == null || instanceId.isBlank() || instanceId.length() > 64) {
                throw new IllegalArgumentException("Valid approval instance required");
            }
            Objects.requireNonNull(status);
        }
    }

    record Diagram(String processDefinitionId, int version, String bpmnXml) {}

    /** The caller must authorize the owning document and verify its binding to this approval round. */
    default java.util.Optional<Diagram> diagram(Long tenantId, long documentId, String instanceId) {
        return java.util.Optional.empty();
    }

    /** Provision a persisted manual document's initial waiting state when the scope has the lifecycle model. */
    default java.util.Optional<Result> open(Long tenantId, long documentId, long actorId) {
        return java.util.Optional.empty();
    }

    /** Earlier definitions may allow resubmission without offering withdrawal after a return. */
    default boolean canWithdrawReturned(Long tenantId, long documentId, String instanceId) {
        return false;
    }

    /** Finish a bound, open lifecycle as part of its authorized logical deletion. */
    default void discard(Long tenantId, long documentId, long actorId, String instanceId) {
        throw new IllegalStateException("Document lifecycle is unavailable");
    }

    Result advance(Command command);
}
