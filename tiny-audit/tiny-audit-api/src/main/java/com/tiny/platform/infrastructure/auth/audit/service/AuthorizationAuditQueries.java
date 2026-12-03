package com.tiny.platform.infrastructure.auth.audit.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Function;

/** Domain-specific audited projections. PLATFORM is the governance catalog, not tenant membership. */
public interface AuthorizationAuditQueries {
    final class BudgetExceeded extends RuntimeException { public BudgetExceeded(String message) { super(message); } }
    enum Domain { TENANT, PLATFORM }
    record Entry(Long id,Long tenantId,String eventType,Long actorUserId,Long targetUserId,String scopeType,
        Long scopeId,Long roleId,String module,String resourcePermission,String eventDetail,String result,
        String resultReason,String ipAddress,LocalDateTime createdAt) {}
    record Result(List<Entry> records,long total,int page,int size) {
        public Result { records=List.copyOf(records); }
    }
    Result list(Domain domain,AuthorizationAuditQuery query,int page,int size);
    Result byEvent(Domain domain,String eventType,int page,int size);
    AuthorizationAuditSummary summary(Domain domain,AuthorizationAuditQuery query);
    List<Entry> byUser(Domain domain,long userId);
    /** Build the bounded response while current policy/source fences are still held. */
    <T>T export(Domain domain,AuthorizationAuditQuery query,String reason,String ticketId,Function<List<Entry>,T> response);
}
