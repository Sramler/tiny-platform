package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.core.oauth.tenant.TenantContext;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.adapter.web.pbac.TinyAuthorizationManager.Scope.*;

class PersistentHttpAuthorizationTest {
    @BeforeEach void platform() { TenantContext.clear(); TenantContext.setActiveScopeType("PLATFORM"); }
    @AfterEach void clear() { TenantContext.clear(); }

    @Test void currentDatabaseSnapshotReplacesPreviouslyCompiledRouteAndScope() {
        var current = new AtomicReference<>(List.of(route("/old", PLATFORM)));
        var catalog = TinyAuthorizationManager.persistent(current::get, Clock.systemUTC());
        assertTrue(allowed(catalog, "/old"));
        current.set(List.of(route("/new", PLATFORM)));
        assertFalse(allowed(catalog, "/old"));
        assertTrue(allowed(catalog, "/new"));
        current.set(List.of(route("/new", TENANT)));
        assertFalse(allowed(catalog, "/new"), "Compiled scope must refresh together with the route attributes");
    }

    @Test void failedSourceNeverUsesPreviouslyAllowedSnapshot() {
        var failure = new AtomicReference<RuntimeException>();
        var catalog = TinyAuthorizationManager.persistent(() -> {
            if (failure.get() != null) throw failure.get();
            return List.of(route("/known", PLATFORM));
        }, Clock.systemUTC());
        assertTrue(allowed(catalog, "/known"));
        failure.set(new IllegalStateException("database unavailable"));
        assertThrows(IllegalStateException.class, () -> allowed(catalog, "/known"));
        assertThrows(IllegalStateException.class, catalog::routes);
        assertThrows(IllegalStateException.class, catalog::snapshot);
    }

    @Test void emptyAndMalformedReplacementCannotReturnOldOrPartiallyCompiledBindings() {
        var current = new AtomicReference<>(List.of(route("/old", PLATFORM)));
        var catalog = TinyAuthorizationManager.persistent(current::get, Clock.systemUTC());
        assertTrue(allowed(catalog, "/old"));
        current.set(List.of());
        assertThrows(IllegalStateException.class, () -> allowed(catalog, "/old"));
        var duplicate = route("/new", PLATFORM);
        current.set(List.of(route("/old", PLATFORM), duplicate, duplicate));
        assertThrows(IllegalArgumentException.class, () -> allowed(catalog, "/old"));
        assertThrows(IllegalArgumentException.class, () -> allowed(catalog, "/new"));
        current.set(List.of(duplicate));
        assertFalse(allowed(catalog, "/old"));
        assertTrue(allowed(catalog, "/new"));
    }

    @Test void oneAuthorizationPinsResolverAndAdmissionToOneSourceRead() {
        var reads = new AtomicInteger();
        Supplier<List<TinyAuthorizationManager.Route>> changing = () -> reads.incrementAndGet() == 1
                ? List.of(route("/known", TENANT)) : List.of(route("/known", PLATFORM));
        var catalog = TinyAuthorizationManager.persistent(changing, Clock.systemUTC());
        assertFalse(allowed(catalog, "/known"));
        assertEquals(1, reads.get(), "A second source read must not substitute a weaker admission after matching");
        assertTrue(allowed(catalog, "/known"));
        assertEquals(2, reads.get());
    }

    @Test void aPendingReadDoesNotBlockANewerCatalogOrReplaceItsAdmission() throws Exception {
        var oldReadStarted = new CountDownLatch(1);
        var finishOldRead = new CountDownLatch(1);
        var reads = new AtomicInteger();
        var catalog = TinyAuthorizationManager.persistent(() -> {
            if (reads.getAndIncrement() != 0) return List.of(route("/new", TENANT));
            oldReadStarted.countDown();
            try {
                if (!finishOldRead.await(5, TimeUnit.SECONDS)) throw new AssertionError("Old read timed out");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
            return List.of(route("/old", PLATFORM));
        }, Clock.systemUTC());
        try (var workers = Executors.newFixedThreadPool(2)) {
            var old = workers.submit(catalog::routes);
            try {
                assertTrue(oldReadStarted.await(2, TimeUnit.SECONDS));
                var concurrent = workers.submit(catalog::routes).get(2, TimeUnit.SECONDS);
                assertEquals(List.of(route("/new", TENANT)), concurrent);
            } finally {
                finishOldRead.countDown();
            }
            assertEquals(List.of(route("/old", PLATFORM)), old.get(2, TimeUnit.SECONDS));
            assertFalse(allowed(catalog, "/old"));
            assertFalse(allowed(catalog, "/new"), "Platform requests must see the new tenant-only admission");
        }
    }

    @Test void managementSnapshotKeepsOneCompleteInspectionView() {
        var reads = new AtomicInteger();
        var current = new AtomicReference<>(List.of(route("/old", PLATFORM)));
        var catalog = TinyAuthorizationManager.persistent(() -> { reads.incrementAndGet(); return current.get(); }, Clock.systemUTC());
        var inspection = catalog.snapshot();
        assertEquals(1, reads.get());
        current.set(List.of(route("/new", PLATFORM)));
        assertEquals("/old", inspection.routes().getFirst().template());
        assertEquals(List.of("test"), inspection.registeredBindingIds(request("/old")));
        assertTrue(inspection.registeredBindingIds(request("/new")).isEmpty());
        assertTrue(allowed(inspection, "/old"));
        assertEquals(1, reads.get(), "An inspection snapshot must not reread individual fields from a newer version");
        assertFalse(allowed(catalog, "/old"));
        assertEquals(2, reads.get());
    }

    @Test void overlappingNewSnapshotStillDeniesEvenAfterPreviouslyValidCache() {
        var current = new AtomicReference<>(List.of(route("/known", PLATFORM)));
        var catalog = TinyAuthorizationManager.persistent(current::get, Clock.systemUTC());
        assertTrue(allowed(catalog, "/known"));
        var generic = new TinyAuthorizationManager.Route("other", "GET", "/{segment}",
                Map.of("segment", TinyAuthorizationManager.VariableType.SEGMENT), "other.read", "other.read", "{segment}",
                PLATFORM, TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
        current.set(List.of(route("/known", PLATFORM), generic));
        assertFalse(allowed(catalog, "/known"));
    }

    @Test void admissionConsumesTheMatchedAttributesWithoutResolvingRequestAgain() {
        var paths = new AtomicInteger();
        var request = new MockHttpServletRequest("GET", "/known") {
            @Override public String getServletPath() {
                return paths.incrementAndGet() == 1 ? "/known" : "/different";
            }
        };
        var catalog = TinyAuthorizationManager.fromRoutes(List.of(route("/known", PLATFORM)), Clock.systemUTC());
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        assertTrue(catalog.authorize(() -> actor, new RequestAuthorizationContext(request)).isGranted());
        assertEquals(1, paths.get(), "Admission must consume the original match, not parse mutable request state again");
    }

    @Test void resolvedMatchIsNotCachedAcrossRequestsOrScopeChanges() {
        var catalog = TinyAuthorizationManager.fromRoutes(List.of(route("/known", PLATFORM)), Clock.systemUTC());
        assertTrue(allowed(catalog, "/known"));
        TenantContext.setActiveScopeType("TENANT");
        TenantContext.setActiveTenantId(3L);
        TenantContext.setActiveScopeId(3L);
        assertFalse(allowed(catalog, "/known"));
        assertFalse(allowed(catalog, "/unknown"));
    }

    private static boolean allowed(TinyAuthorizationManager catalog, String path) {
        var actor = UsernamePasswordAuthenticationToken.authenticated("7", null, List.of());
        return catalog.authorize(() -> actor, new RequestAuthorizationContext(request(path))).isGranted();
    }
    private static MockHttpServletRequest request(String path) { return new MockHttpServletRequest("GET", path); }
    private static TinyAuthorizationManager.Route route(String path, TinyAuthorizationManager.Scope scope) {
        return new TinyAuthorizationManager.Route("test", "GET", path, Map.of(), "test.read", "test.read", "query", scope,
                TinyAuthorizationManager.AuthenticationCheck.SCOPE_ONLY);
    }
}
