package com.tiny.platform.accesscontrol.adapter.web.pbac;

import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.PLATFORM_OR_TENANT;

import static org.junit.jupiter.api.Assertions.*;
import com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

class TinyAuthorizationManagerTest {
    @AfterEach void clear() { TenantContext.clear(); VerifiedCredentialContext.clear(); }

    @Test void acceptedHttpRequestStillCannotExecuteAnUnauthorizedObject() {
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        TenantContext.setActiveScopeType("PLATFORM");
        var route = new TinyAuthorizationManager.Route("probe", "GET", "/test/{id}",
            java.util.Map.of("id", TinyAuthorizationManager.VariableType.POSITIVE_LONG), "test.read", "test.read",
            "{id}", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
        var http = TinyAuthorizationManager.fromRoutes(List.of(route), Clock.systemUTC());
        assertTrue(http.authorize(() -> actor, context("GET", "/test/12")).isGranted());
        var registry = new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry(List.of(
            new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation("access:test:read", "test",
                java.util.Set.of("test.read"), new com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema(java.util.Map.of(
                    new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute(
                        com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace.SUBJECT,"id"),
                    com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema.Type.TEXT)))));
        var bundle = new com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle(1,List.of(),registry,java.util.Set.of(),List.of());
        var scope = new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope(
            com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM,"platform");
        var core = com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.forObjects(registry,
            i -> new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Authority("7",scope,true,
                List.of(),bundle,1,Instant.parse("2026-11-01T00:01:00Z"),java.util.Map.of()),
            (i,a) -> new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Target(i.resourceId(),java.util.Map.of()),
            Clock.fixed(Instant.parse("2026-11-01T00:00:00Z"), ZoneOffset.UTC), audit -> {},java.util.Map.of(), deadline -> {});
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        assertThrows(com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected.class,
            () -> core.execute(http.resolve(new MockHttpServletRequest("GET","/test/12")).orElseThrow(), calls::incrementAndGet));
        assertEquals(0,calls.get());
    }

    @Test void unknownAndAmbiguousBindingsDenyBeforeAdmission() {
        var one = new TinyAuthorizationManager.Route("one", "GET", "/test/{id}", java.util.Map.of("id", TinyAuthorizationManager.VariableType.POSITIVE_LONG), "test.read", "test.read", "{id}", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
        var two = new TinyAuthorizationManager.Route("two", "GET", "/test/1", java.util.Map.of(), "test.read", "test.read", "one", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
        var catalog = TinyAuthorizationManager.fromRoutes(List.of(one, two), Clock.systemUTC());
        TenantContext.setActiveScopeType("PLATFORM");
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        assertFalse(catalog.authorize(() -> actor, context("GET", "/test/1")).isGranted());
        assertFalse(catalog.authorize(() -> actor, context("GET", "/unknown")).isGranted());
        assertThrows(IllegalStateException.class, () -> catalog.resolve(new MockHttpServletRequest("GET", "/test/1")));
        assertThrows(IllegalArgumentException.class, () -> TinyAuthorizationManager.fromRoutes(List.of(one, one), Clock.systemUTC()));
    }
    @Test void sharedCommandRoutePreservesCredentialChecksWithoutTrustingRequestBody() {
        Instant now=Instant.parse("2026-11-09T00:00:00Z");
        var route=new TinyAuthorizationManager.Route("control","POST","/controls/{id}",
            java.util.Map.of("id",TinyAuthorizationManager.VariableType.POSITIVE_LONG),"unused.parent","unused.parent","{id}",
            PLATFORM_OR_TENANT,TinyAuthorizationManager.AuthenticationCheck.HTTP_AND_FINAL_PEP,List.of(
                new TinyAuthorizationManager.ExecutionCommand("PAUSE","tenant.pause","platform.pause"),
                new TinyAuthorizationManager.ExecutionCommand("RESUME","tenant.resume","platform.resume")));
        var manager=TinyAuthorizationManager.fromRoutes(List.of(route),Clock.fixed(now,ZoneOffset.UTC));
        tenant(21);var actor=nativeActor(7,21L);var request=context("POST","/controls/4");
        assertFalse(manager.authorize(()->actor,request).isGranted());
        try(var ignored=VerifiedCredentialContext.bind(original(now,VerifiedCredentialContext.Kind.REQUEST,now.plusSeconds(60),now.plusSeconds(60)))) {
            assertTrue(manager.authorize(()->actor,request).isGranted());
            assertFalse(manager.authorize(()->nativeActor(8,21L),request).isGranted());
            tenant(22);assertFalse(manager.authorize(()->actor,request).isGranted());tenant(21);
            assertTrue(manager.resolve(request.getRequest()).isEmpty(),"HTTP must not select a command without the real business parser");
        }
        try(var ignored=VerifiedCredentialContext.bind(original(now,VerifiedCredentialContext.Kind.REQUEST,now,now))) {
            assertFalse(manager.authorize(()->actor,request).isGranted());
        }
    }

    @Test void overlappingDeclarationsInsideOneBindingAlsoDeny() {
        var routes = List.of(new TinyAuthorizationManager.Route("probe", "GET", "/test/{id}", java.util.Map.of("id", TinyAuthorizationManager.VariableType.POSITIVE_LONG), "test.read", "test.read", "{id}", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY),
                new TinyAuthorizationManager.Route("probe", "GET", "/test/1", java.util.Map.of(), "test.other", "test.other", "one", PLATFORM_OR_TENANT, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY));
        var catalog = TinyAuthorizationManager.fromRoutes(routes, Clock.systemUTC());
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        TenantContext.setActiveScopeType("PLATFORM");
        assertFalse(catalog.authorize(() -> actor, context("GET", "/test/1")).isGranted());
        assertFalse(catalog.authorize(() -> actor, context("GET", "/test/1")).isGranted());
    }

    @Test void workflowSnapshotsRemainPlatformOnlyWhileOrdinaryReadsAreShared() {
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        for (String kind : List.of("roles", "permissions")) {
            TenantContext.clear();
            TenantContext.setActiveScopeType("PLATFORM");
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor,
                    context("GET", "/sys/" + kind + "/12/workflow-snapshot")).isGranted());
            TenantContext.setActiveScopeType("TENANT");
            TenantContext.setActiveTenantId(3L);
            TenantContext.setActiveScopeId(3L);
            assertFalse(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor,
                    context("GET", "/sys/" + kind + "/12/workflow-snapshot")).isGranted());
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor,
                    context("GET", "/sys/" + kind + "/12")).isGranted());
        }
    }

    @Test void declaredAndComplexSchedulingBindingsRejectCrossScopeRoutes() {
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        List<String> paths = List.of("scheduling/tasks", "scheduling/task-types/4", "scheduling/chains/4",
                "scheduling/executors", "scheduling/audits/4", "scheduling/chains/4/versions/5", "export/tasks/example",
                "role-constraints/violations", "role-constraints/hierarchy");
        for (String path : paths) {
            TenantContext.clear();
            TenantContext.setActiveScopeType("PLATFORM");
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor, context("GET", "/platform/" + path)).isGranted(), path);
            assertFalse(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor, context("GET", "/sys/" + path)).isGranted(), path);
            TenantContext.setActiveScopeType("TENANT");
            TenantContext.setActiveTenantId(3L);
            TenantContext.setActiveScopeId(3L);
            assertTrue(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor, context("GET", "/sys/" + path)).isGranted(), path);
            assertFalse(com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.STANDARD.authorize(() -> actor, context("GET", "/platform/" + path)).isGranted(), path);
        }
    }

    @Test void catalogPreservesNativeOriginalCredentialKindSubjectAndScopeChecks() {
        Instant now = Instant.parse("2020-01-01T00:00:00Z");
        var catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.standard(Clock.fixed(now, ZoneOffset.UTC));
        var actor = nativeActor(7L, 21L);
        List<RequestAuthorizationContext> entries = List.of(
                context("POST", "/export/prepare/sync"),
                context("GET", "/sys/users/current/avatar"),
                context("GET", "/self/identity/profile"));
        tenant(21L);
        for (var entry : entries) {
            assertFalse(catalog.authorize(() -> actor, entry).isGranted(), "No original proof must deny " + entry.getRequest().getRequestURI());
        }
        try (var ignored = VerifiedCredentialContext.bind(original(now, VerifiedCredentialContext.Kind.REQUEST,
                now.plusSeconds(60), now.plusSeconds(30)))) {
            for (var entry : entries) {
                assertTrue(catalog.authorize(() -> actor, entry).isGranted(), entry.getRequest().getRequestURI());
                assertFalse(catalog.authorize(() -> nativeActor(8L, 21L), entry).isGranted(), "Another subject cannot borrow proof");
            }
            tenant(22L);
            for (var entry : entries) assertFalse(catalog.authorize(() -> actor, entry).isGranted(), "Different tenant must deny");
            TenantContext.clear();
            TenantContext.setActiveScopeType("PLATFORM");
            for (var entry : entries) assertFalse(catalog.authorize(() -> actor, entry).isGranted(), "Different scope type must deny");
        }
        tenant(21L);
        try (var ignored = VerifiedCredentialContext.bind(original(now, VerifiedCredentialContext.Kind.DELEGATION,
                now.plusSeconds(60), now.plusSeconds(30)))) {
            for (var entry : entries) assertFalse(catalog.authorize(() -> actor, entry).isGranted(), "Worker proof is not HTTP request proof");
        }
    }

    @Test void catalogPassesItsClockToNativeExportAndRejectsDeadlineEquality() {
        Instant now = Instant.parse("2020-01-01T00:00:00Z");
        var catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.standard(Clock.fixed(now, ZoneOffset.UTC));
        var actor = nativeActor(7L, 21L);
        var entry = context("POST", "/export/prepare/sync");
        tenant(21L);
        // A historical fixed clock makes accidental use of Clock.systemUTC observable.
        try (var ignored = VerifiedCredentialContext.bind(original(now, VerifiedCredentialContext.Kind.REQUEST,
                now.plusSeconds(60), now.plusSeconds(30)))) {
            assertTrue(catalog.authorize(() -> actor, entry).isGranted());
        }
        for (Instant deadline : List.of(now, now.minusSeconds(1))) {
            try (var ignored = VerifiedCredentialContext.bind(original(now, VerifiedCredentialContext.Kind.REQUEST,
                    now.plusSeconds(60), deadline))) {
                assertFalse(catalog.authorize(() -> actor, entry).isGranted(), "Authority deadline equality/expiry must deny");
            }
            try (var ignored = VerifiedCredentialContext.bind(original(now, VerifiedCredentialContext.Kind.REQUEST,
                    deadline, deadline))) {
                assertFalse(catalog.authorize(() -> actor, entry).isGranted(), "Authentication deadline equality/expiry must deny");
            }
        }
    }

    private static UsernamePasswordAuthenticationToken nativeActor(long userId, Long tenantId) {
        var user = new SecurityUser(userId, tenantId, "contract-actor", "", List.of(), true, true, true, true);
        return UsernamePasswordAuthenticationToken.authenticated(user, null, List.of());
    }

    private static void tenant(long id) {
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveTenantId(id);
        TenantContext.setActiveScopeId(id);
    }

    private static VerifiedCredentialContext.Snapshot original(Instant now, VerifiedCredentialContext.Kind kind,
                                                              Instant authenticationUntil, Instant authorityUntil) {
        var proof = new CredentialRealmProof(7, 31, 1,
                new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL, null),
                "FACTOR_PASSWORD", now.minusSeconds(30),
                new CredentialRealmProof.VerificationOrigin("1", Instant.EPOCH, "TENANT", 21L, 21L, "1", Instant.EPOCH));
        return new VerifiedCredentialContext.Snapshot(7, 21L, "TENANT", 21L, "a".repeat(64),
                now.minusSeconds(60), authenticationUntil, authorityUntil, List.of(proof), kind);
    }

    private static RequestAuthorizationContext context(String method, String path) {
        return new RequestAuthorizationContext(new MockHttpServletRequest(method, path));
    }
}
