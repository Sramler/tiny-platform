package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CurrentResourceActorTest {
    private final Authentication authenticated = UsernamePasswordAuthenticationToken.authenticated("actor", "unused", List.of());

    @Test void requireReadsCurrentSecurityAndTenantContextsWithoutCaching() {
        var auth = UsernamePasswordAuthenticationToken.authenticated(
                new com.tiny.platform.core.oauth.model.SecurityUser(7L, 3L, "actor", null, List.of(), true, true, true, true),
                null, List.of());
        try {
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
            com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeType("TENANT");
            com.tiny.platform.core.oauth.tenant.TenantContext.setActiveTenantId(3L);
            com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(3L);
            var actor = CurrentResourceActor.require("rejected");
            assertEquals(7L, actor.actor());
            assertEquals(3L, actor.tenant());
            assertSame(auth, actor.authentication());
            com.tiny.platform.core.oauth.tenant.TenantContext.setActiveScopeId(4L);
            assertThrows(AccessDeniedException.class, () -> CurrentResourceActor.require("rejected"));
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            assertThrows(AccessDeniedException.class, () -> CurrentResourceActor.require("rejected"));
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            com.tiny.platform.core.oauth.tenant.TenantContext.clear();
        }
    }

    @Test void acceptsOnlyExactPlatformOrTenantScope() {
        var platform = CurrentResourceActor.validate(authenticated, 7L, "PLATFORM", null, null, null, "rejected");
        assertTrue(platform.platform());
        assertEquals(new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"), platform.scope());
        var tenant = CurrentResourceActor.validate(authenticated, 7L, "TENANT", 3L, 3L, 3L, "rejected");
        assertFalse(tenant.platform());
        assertEquals(3L, tenant.tenant());
        assertSame(authenticated, tenant.authentication());
    }

    @Test void rejectsAnonymousUnauthenticatedAndMissingStableIdentity() {
        denied(null, 7L, "PLATFORM", null, null, null);
        denied(UsernamePasswordAuthenticationToken.unauthenticated("actor", "unused"), 7L, "PLATFORM", null, null, null);
        denied(new AnonymousAuthenticationToken("key", "anonymous", List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))), 7L, "PLATFORM", null, null, null);
        denied(authenticated, null, "PLATFORM", null, null, null);
        denied(authenticated, 0L, "PLATFORM", null, null, null);
    }

    @Test void rejectsScopeConfusionRatherThanInferringOwner() {
        denied(authenticated, 7L, "PLATFORM", 3L, null, null);
        denied(authenticated, 7L, "PLATFORM", null, 3L, null);
        denied(authenticated, 7L, "PLATFORM", null, null, 3L);
        denied(authenticated, 7L, "TENANT", null, null, null);
        denied(authenticated, 7L, "TENANT", 0L, 0L, 0L);
        denied(authenticated, 7L, "TENANT", 3L, 4L, 3L);
        denied(authenticated, 7L, "TENANT", 3L, 3L, 4L);
        denied(authenticated, 7L, "TENANT", 3L, 3L, null);
        denied(authenticated, 7L, "platform", null, null, null);
        denied(authenticated, 7L, null, null, null, null);
    }

    private static void denied(Authentication auth, Long actor, String scope, Long tenant, Long scopeId, Long resolvedTenant) {
        var failure = assertThrows(AccessDeniedException.class,
                () -> CurrentResourceActor.validate(auth, actor, scope, tenant, scopeId, resolvedTenant, "exact owner required"));
        assertEquals("exact owner required", failure.getMessage());
    }
}
