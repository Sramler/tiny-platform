package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.VariableType.POSITIVE_LONG;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.PLATFORM;
import static org.junit.jupiter.api.Assertions.*;

/** Fixed adversarial cases independent of the production route inventory generator. */
class ResourceAttributeBoundaryRegressionTest {
    private static final Instant NOW = Instant.parse("2026-10-23T00:00:00Z");
    private final TinyAuthorizationManager catalog = com.tiny.platform.accesscontrol.adapter.web.pbac.HttpResourceBindingFixture.standard(Clock.fixed(NOW, ZoneOffset.UTC));

    @AfterEach void clear() { TenantContext.clear(); VerifiedCredentialContext.clear(); }

    @Test void multiIdentifierGrantTargetKeepsParentAndChildOrder() {
        platform();
        var read = catalog.resolve(request("GET", "/sys/roles/7/permission-grants/19")).orElseThrow();
        assertEquals("role.grant-condition.read", read.executionPoint());
        assertEquals("7:19", read.resourceId());
        var write = catalog.resolve(request("PUT", "/sys/roles/19/permission-grants/7")).orElseThrow();
        assertEquals("role.grant-condition.write", write.executionPoint());
        assertEquals("19:7", write.resourceId());
        assertEquals("9223372036854775807:19", catalog.resolve(request("GET",
                "/sys/roles/9223372036854775807/permission-grants/19")).orElseThrow().resourceId());
    }

    @Test void malformedEitherGrantIdentifierCannotProducePartialOrNormalizedTarget() {
        platform();
        for (String id : List.of("0", "00", "01", "-1", "+1", "9223372036854775808", "%31", "7%2F19", "7;ignored", " 7")) {
            for (String path : List.of("/sys/roles/" + id + "/permission-grants/19", "/sys/roles/7/permission-grants/" + id)) {
                assertTrue(catalog.resolve(request("GET", path)).isEmpty(), path);
                assertFalse(admit("GET", path), path);
            }
        }
        assertFalse(admit("POST", "/sys/roles/7/permission-grants/19"));
        assertFalse(admit("GET", "/sys/roles/7/permission-grants/19/"));
    }

    @Test void exactServletPathAndContextPathCannotChangeTheGrantTarget() {
        platform();
        var contextPathRequest = request("GET", "/tiny/sys/roles/7/permission-grants/19");
        contextPathRequest.setContextPath("/tiny");
        assertEquals("7:19", catalog.resolve(contextPathRequest).orElseThrow().resourceId());
        contextPathRequest.setServletPath("/sys/roles/23/permission-grants/29");
        assertEquals("23:29", catalog.resolve(contextPathRequest).orElseThrow().resourceId());
        var misleadingPrefix = request("GET", "/tiny-other/sys/roles/7/permission-grants/19");
        misleadingPrefix.setContextPath("/tiny");
        assertTrue(catalog.resolve(misleadingPrefix).isEmpty());
    }

    @Test void declarationScopeStillSeparatesPlatformUserAndTenantUserDespiteIdenticalNumericTarget() {
        platform();
        assertTrue(admit("GET", "/platform/users/7"));
        assertFalse(admit("GET", "/sys/users/7"));
        TenantContext.setActiveScopeId(21L);
        assertFalse(admit("GET", "/platform/users/7"));
        tenant();
        assertTrue(admit("GET", "/sys/users/7"));
        assertFalse(admit("GET", "/platform/users/7"));
        TenantContext.setActiveScopeId(22L);
        assertFalse(admit("GET", "/sys/users/7"));
        TenantContext.setActiveScopeType("GLOBAL");
        assertFalse(admit("GET", "/sys/users/7"));
    }

    @Test void aResourceRegistrationIsNotAnAuthenticationGrant() {
        platform();
        var request = request("PATCH", "/platform/users/7/roles");
        assertEquals(List.of("PlatformUser"), catalog.registeredBindingIds(request));
        var context = new RequestAuthorizationContext(request);
        assertFalse(catalog.authorize(() -> null, context).isGranted());
        assertFalse(catalog.authorize(() -> UsernamePasswordAuthenticationToken.unauthenticated("7", "ignored"), context).isGranted());
        assertFalse(admit("GET", "/unregistered-resource"));
    }

    @Test void overlappingAttributeRoutesDenyBeforeAnyPermissiveDelegate() {
        var attributes = new TinyAuthorizationManager.Binding(List.of(
                new TinyAuthorizationManager.Route("overlap", "GET", "/guard/{id}", Map.of("id", POSITIVE_LONG),
                        "test.read", "test.read", "{id}", PLATFORM, SCOPE_ONLY),
                new TinyAuthorizationManager.Route("overlap", "GET", "/guard/7", Map.of(),
                        "test.other", "test.other", "seven", PLATFORM, SCOPE_ONLY)));
        var overlapping = TinyAuthorizationManager.fromRoutes(attributes.routes(), Clock.fixed(NOW, ZoneOffset.UTC));
        platform();
        assertFalse(overlapping.authorize(() -> actor(), new RequestAuthorizationContext(request("GET", "/guard/7"))).isGranted());
        assertThrows(IllegalStateException.class, () -> overlapping.resolve(request("GET", "/guard/7")));
    }

    @Test void credentialAttributesPreserveDeadlineLocationWithoutRenewingOriginalEvidence() {
        tenant();
        var expired = original(VerifiedCredentialContext.Kind.REQUEST, NOW);
        try (var ignored = VerifiedCredentialContext.bind(expired)) {
            assertFalse(admit("POST", "/export/prepare/sync"));
            assertFalse(admit("POST", "/demo/export-usage/commit/create"));
            // These only enter the final application PEP, which still enforces the original deadline.
            assertTrue(admit("GET", "/sys/users/current/avatar"));
            assertTrue(admit("GET", "/self/identity/profile"));
            assertSame(expired, VerifiedCredentialContext.current());
            assertEquals(NOW, VerifiedCredentialContext.current().authorityUntil());
        }
        try (var ignored = VerifiedCredentialContext.bind(original(VerifiedCredentialContext.Kind.DELEGATION, NOW.plusSeconds(60)))) {
            assertFalse(admit("GET", "/self/identity/profile"));
        }
        assertFalse(admit("GET", "/self/identity/profile"));
    }

    private boolean admit(String method, String path) {
        return catalog.authorize(() -> actor(), new RequestAuthorizationContext(request(method, path))).isGranted();
    }
    private UsernamePasswordAuthenticationToken actor() {
        return UsernamePasswordAuthenticationToken.authenticated(new SecurityUser(7L, TenantContext.getActiveTenantId(),
                "boundary-test", "", List.of(), true, true, true, true), null, List.of());
    }
    private static MockHttpServletRequest request(String method, String path) { return new MockHttpServletRequest(method, path); }
    private static void platform() { TenantContext.clear(); TenantContext.setActiveScopeType("PLATFORM"); }
    private static void tenant() {
        TenantContext.clear(); TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveTenantId(21L); TenantContext.setActiveScopeId(21L);
    }
    private static VerifiedCredentialContext.Snapshot original(VerifiedCredentialContext.Kind kind, Instant until) {
        var proof = new CredentialRealmProof(7, 31, 1,
                new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL, null), "FACTOR_PASSWORD", NOW.minusSeconds(60),
                new CredentialRealmProof.VerificationOrigin("1", Instant.EPOCH, "TENANT", 21L, 21L, "1", Instant.EPOCH));
        return new VerifiedCredentialContext.Snapshot(7, 21L, "TENANT", 21L, "a".repeat(64), Instant.EPOCH,
                NOW.plusSeconds(60), until, List.of(proof), kind);
    }
}
