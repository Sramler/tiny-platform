package com.tiny.platform.infrastructure.export.core;

/** Domain callback for the existing authorized workflow task transaction. */
public interface DemoUsageApprovalWriteback {
    void requireWorkflowReviewer(Long tenant, long id, long actor, String instance);

    void applyWorkflowDecision(Long tenant, long id, long actor, String instance,
                               DemoUsageDocument.Transition decision, String reason);
}
