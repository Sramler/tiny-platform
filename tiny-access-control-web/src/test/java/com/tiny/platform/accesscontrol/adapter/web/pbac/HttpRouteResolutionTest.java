package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.VariableType.*;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.AuthenticationCheck.*;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.*;

class HttpRouteResolutionTest {
    @Test void rejectsMalformedAndOverflowingIdentifiersWithoutNormalizingAliases() {
        var binding = HttpResourceBindingFixture.binding("SchedulingChainVersion");
        for (String id : List.of("0", "01", "-1", "9223372036854775808", "%31", "1;foo"))
            assertTrue(binding.resolve(new MockHttpServletRequest("GET", "/platform/scheduling/chains/" + id + "/versions")).isEmpty(), id);
        var numbering = HttpResourceBindingFixture.binding("NumberingRule");
        assertTrue(numbering.resolve(new MockHttpServletRequest("DELETE", "/sys/numbering/rules/r/versions/2147483648")).isEmpty());
        assertTrue(numbering.resolve(new MockHttpServletRequest("DELETE", "/sys/numbering/rules/r/versions/2147483647")).isPresent());
    }
    @Test void preservesTargetCompositionAndValidatesEveryParentId() {
        var binding = HttpResourceBindingFixture.binding("SchedulingChainVersion");
        var invocation = binding.resolve(new MockHttpServletRequest("POST", "/platform/scheduling/chains/18/versions")).orElseThrow();
        assertEquals("18/new", invocation.resourceId());
        assertTrue(binding.resolve(new MockHttpServletRequest("GET", "/platform/scheduling/chains/9223372036854775808/versions/2")).isEmpty());
        var numbering = HttpResourceBindingFixture.binding("NumberingRule");
        assertEquals("version:rule:2", numbering.resolve(new MockHttpServletRequest("POST", "/sys/numbering/rules/rule/versions/2/publish")).orElseThrow().resourceId());
    }
    @Test void preservesBusinessFieldBoundsAndCanonicalUuid() {
        var flow = HttpResourceBindingFixture.binding("NumberingBusinessFlow");
        assertTrue(flow.resolve(new MockHttpServletRequest("GET", "/sys/numbering/business-flow/" + "a".repeat(64) + "/" + "b".repeat(128) + "/relations")).isPresent());
        assertTrue(flow.resolve(new MockHttpServletRequest("GET", "/sys/numbering/business-flow/" + "a".repeat(65) + "/b/relations")).isEmpty());
        assertTrue(flow.resolve(new MockHttpServletRequest("GET", "/sys/numbering/business-flow/a;b/c/relations")).isEmpty());
        var policies = HttpResourceBindingFixture.binding("PolicyPublication");
        assertTrue(policies.resolve(new MockHttpServletRequest("POST", "/platform/policies/proposals/aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa/approve")).isPresent());
        assertTrue(policies.resolve(new MockHttpServletRequest("POST", "/platform/policies/proposals/AAAAAAAA-AAAA-AAAA-AAAA-AAAAAAAAAAAA/approve")).isEmpty());
    }
    @Test void ambiguousDeclarationsFailClosed() {
        var attributes = new TinyAuthorizationManager.Binding(List.of(
                new TinyAuthorizationManager.Route("a", "GET", "/x/{id}", Map.of("id", POSITIVE_LONG), "a", "a", "{id}", PLATFORM, SCOPE_ONLY),
                new TinyAuthorizationManager.Route("b", "GET", "/x/{value}", Map.of("value", SEGMENT), "b", "b", "{value}", PLATFORM, SCOPE_ONLY)));
        assertThrows(TinyAuthorizationManager.AmbiguousBindingException.class, () -> attributes.resolve(new MockHttpServletRequest("GET", "/x/1")));
    }
    @Test void resourceExpressionDoesNotRecursivelyInterpolateUserInput() {
        var attributes = new TinyAuthorizationManager.Binding(List.of(new TinyAuthorizationManager.Route("a", "GET", "/x/{code}/{id}", Map.of("code", SEGMENT, "id", POSITIVE_LONG), "a", "a", "{code}:{id}", TENANT, SCOPE_ONLY)));
        assertEquals("{id}:7", attributes.resolve(new MockHttpServletRequest("GET", "/x/{id}/7")).orElseThrow().resourceId());
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Route("a", "GET", "/x/{id}", Map.of("id", POSITIVE_LONG), "a", "a", "{unknown}", TENANT, SCOPE_ONLY));
    }
    @Test void credentialBoundariesRemainResourceAttributes() {
        assertTrue(HttpResourceBindingFixture.binding("NativeAvatar").routes().stream().allMatch(r -> r.authenticationCheck() == FINAL_PEP));
        assertTrue(HttpResourceBindingFixture.binding("NativeIdentity").routes().stream().allMatch(r -> r.authenticationCheck() == FINAL_PEP));
        assertTrue(HttpResourceBindingFixture.binding("NativeExport").routes().stream().allMatch(r -> r.authenticationCheck() == HTTP_AND_FINAL_PEP));
        assertTrue(HttpResourceBindingFixture.binding("NativeDemoUsage").routes().stream().allMatch(r -> r.authenticationCheck() == HTTP_AND_FINAL_PEP));
        assertEquals(56, HttpResourceBindingFixture.routes().stream().map(TinyAuthorizationManager.Route::bindingId).distinct().count());
    }
    @Test void incompleteAndDuplicateDeclarationsFailBeforeServingRequests() {
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Route("a", "GET", "/x/{id}", Map.of(), "a", "a", "{id}", PLATFORM, SCOPE_ONLY));
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Route("a", "GET", "/x", Map.of("id", POSITIVE_LONG), "a", "a", "self", PLATFORM, SCOPE_ONLY));
        var route = new TinyAuthorizationManager.Route("a", "GET", "/x/{id}", Map.of("id", POSITIVE_LONG), "a", "a", "{id}", PLATFORM, SCOPE_ONLY);
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Binding(List.of(route, route)));
        assertThrows(IllegalArgumentException.class, () -> new TinyAuthorizationManager.Binding(List.of(new TinyAuthorizationManager.Route("a", "GET", "/x/{id}/{id}", Map.of("id", POSITIVE_LONG), "a", "a", "{id}", PLATFORM, SCOPE_ONLY))));
    }
    @Test void callerCannotMutatePublishedResourceDeclarations() {
        var route = new TinyAuthorizationManager.Route("a", "GET", "/x", Map.of(), "a", "a", "self", PLATFORM, SCOPE_ONLY);
        var source = new ArrayList<>(List.of(route));
        var attributes = new TinyAuthorizationManager.Binding(source);
        source.clear();
        assertTrue(attributes.resolve(new MockHttpServletRequest("GET", "/x")).isPresent());
        assertThrows(UnsupportedOperationException.class, () -> attributes.routes().clear());
    }
}
