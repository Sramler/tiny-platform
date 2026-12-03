package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import tools.jackson.databind.ObjectMapper;

/** Synchronous durable decision audit; persistence failure blocks execution. */
public final class PolicyPublicationDecisionAudit implements Consumer<AuditRecord> {
    private final AuthorizationAuditService audit;
    private final ObjectMapper mapper;
    private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;
    public PolicyPublicationDecisionAudit(AuthorizationAuditService audit, ObjectMapper mapper,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {
        this.registry=Objects.requireNonNull(registry);this.audit = Objects.requireNonNull(audit); this.mapper = Objects.requireNonNull(mapper);
    }
    @Override public void accept(AuditRecord record) {
        audit.log("PBAC_DECISION", null, null, null, "PLATFORM", null, "policy-release",
            PolicyPublication.operations(registry).requireExecutionPoint(record.invocation().executionPoint()).action(),
            mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(),
                "resourceId", record.invocation().resourceId(), "executionPoint", record.invocation().executionPoint(),
                "subjectId", record.subjectId(), "scope", record.scope(), "decidedAt", record.at(),
                "grantIds", record.decision().grantIds(), "policyIds", record.decision().policyIds(),
                "obligations", record.decision().obligations())), record.decision().outcome().name(), record.decision().reason());
    }
}
