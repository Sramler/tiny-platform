package com.tiny.platform.infrastructure.auth.audit.service;

import com.tiny.platform.infrastructure.auth.audit.domain.AuthorizationAuditLog;

/** Decision evidence must survive the caller's rollback. Failures propagate to the PEP. */
@FunctionalInterface
public interface DurableAuthorizationAuditWriter {
    AuthorizationAuditLog append(AuthorizationAuditLog entry);

    default void appendAll(java.util.List<AuthorizationAuditLog> entries) {
        entries.forEach(this::append);
    }
}
