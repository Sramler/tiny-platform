package com.tiny.platform.infrastructure.auth.role.pbac;
import java.util.Set;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord;
import com.tiny.platform.infrastructure.auth.audit.service.AuthorizationAuditService;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import tools.jackson.databind.ObjectMapper;

/** Synchronous durable decision audit; persistence failure blocks execution. */
public final class PlatformRoleApprovalDecisionAudit implements Consumer<AuditRecord> {
 private final com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry;

    private final AuthorizationAuditService audit;
    private final ObjectMapper mapper;
    public PlatformRoleApprovalDecisionAudit(AuthorizationAuditService audit, ObjectMapper mapper,com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry) {this.registry=java.util.Objects.requireNonNull(registry);
        this.audit = Objects.requireNonNull(audit); this.mapper = Objects.requireNonNull(mapper);
    }
    @Override public void accept(AuditRecord record) {
        audit.log("PBAC_DECISION", null, null, null, "PLATFORM", null, "role-approval",
            registry.requireExecutionPoint(record.invocation().executionPoint()).action(),
            mapper.writeValueAsString(Map.of("policyEpoch", record.policyEpoch(),
                "resourceId", record.invocation().resourceId(), "executionPoint", record.invocation().executionPoint(),
                "subjectId", record.subjectId(), "scope", record.scope(), "decidedAt", record.at(),
                "grantIds", record.decision().grantIds(), "policyIds", record.decision().policyIds(),
                "obligations", record.decision().obligations())), record.decision().outcome().name(), record.decision().reason());
    }
}
