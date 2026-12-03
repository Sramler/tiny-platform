package com.tiny.platform.infrastructure.auth.audit.service;

import com.tiny.platform.core.oauth.service.AuthenticationAuditQuery;
import com.tiny.platform.core.oauth.service.AuthenticationAuditSummary;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Function;

/** Current policy-filtered authentication audit projections; session credentials never leave this port. */
public interface AuthenticationAuditQueries {
    final class BudgetExceeded extends RuntimeException { public BudgetExceeded(String message) { super(message); } }
    enum Domain { TENANT, PLATFORM }
    record Entry(Long id,Long tenantId,Long userId,String username,String eventType,Boolean success,
        String authenticationProvider,String authenticationFactor,String ipAddress,String userAgent,
        String sessionReference,String tokenId,String tenantResolutionCode,String tenantResolutionSource,LocalDateTime createdAt) {}
    record Result(List<Entry> records,long total,int page,int size) {
        public Result { records=List.copyOf(records); }
    }
    record LoginEntry(Long id,String eventType,Boolean success,String authenticationProvider,String authenticationFactor,
        String ipAddress,String userAgent,LocalDateTime createdAt) {}
    record LoginResult(List<LoginEntry> records,long total,int page,int size) {
        public LoginResult { records=List.copyOf(records); }
    }
    LoginResult currentLoginHistory(int page,int size);
    Result list(Domain domain,AuthenticationAuditQuery query,int page,int size);
    AuthenticationAuditSummary summary(Domain domain,AuthenticationAuditQuery query);
    /** Render the bounded response before releasing current authorization fences. */
    <T>T export(Domain domain,AuthenticationAuditQuery query,String reason,String ticketId,Function<List<Entry>,T> response);
}
