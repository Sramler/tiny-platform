package com.tiny.platform.core.oauth.interceptor;

/** Identity and active-scope facts needed by HTTP request auditing. */
public interface HttpAuditIdentityResolver {
    String currentIssuer();

    String currentUserId();

    Long currentActiveTenantId();
}
