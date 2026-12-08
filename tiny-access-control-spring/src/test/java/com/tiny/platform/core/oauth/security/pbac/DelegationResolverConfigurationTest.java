package com.tiny.platform.core.oauth.security.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.security.DelegationResourceResolver;
import com.tiny.platform.core.oauth.security.TokenSecurityStateService;
import com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.lang.reflect.InvocationTargetException;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DelegationResolverConfigurationTest {
    private OperationRegistry configuration(String action, String version) {
        return new OperationRegistry(List.of(new OperationRegistry.Operation(action, "owned-object",
                Set.of("owned.read"), new AttributeSchema(Map.of()))), version);
    }

    private DelegationResourceResolver owner(OperationRegistry registry) {
        return new DelegationResourceResolver() {
            public Set<String> actions() { return Set.of(registry.requireExecutionPoint("owned.read").action()); }
            public Resource resolve(DelegationAuthority.Binding binding, DelegationAuthority.Stage stage) {
                throw new AssertionError("Routing alone must never execute business operations");
            }
        };
    }

    private JdbcDelegationCurrentAuthority authority(OperationRegistry registry, List<DelegationResourceResolver> owners) {
        return new JdbcDelegationCurrentAuthority(AuthenticationFreshnessPolicy.defaults(), mock(DataSource.class),
                mock(AuthorizationSourceProofReader.class), mock(TokenSecurityStateService.class),
                mock(JdbcPolicyReleaseStore.class), registry, owners, new WorkloadCredentialAuthenticator(Map.of()),
                new tools.jackson.databind.ObjectMapper(), Clock.fixed(Instant.parse("2026-10-31T00:00:00Z"), ZoneOffset.UTC),
                ZoneOffset.UTC, ignored -> {});
    }

    @SuppressWarnings("unchecked")
    private Map<String, DelegationResourceResolver> owners(JdbcDelegationCurrentAuthority authority) throws Exception {
        var method = JdbcDelegationCurrentAuthority.class.getDeclaredMethod("currentResolvers");
        method.setAccessible(true);
        return (Map<String, DelegationResourceResolver>) method.invoke(authority);
    }

    @Test void permissionMappingChangesUpdateImplementationRoutingWithoutRestartOrStaleAlias() throws Exception {
        var state = new AtomicReference<>(configuration("tenant:old:read", "1"));
        var live = OperationRegistry.configured(state::get);
        var owner = owner(live);
        var authority = authority(live, List.of(owner));
        assertEquals(Map.of("tenant:old:read", owner), owners(authority));
        state.set(configuration("tenant:renamed:read", "2"));
        assertEquals(Map.of("tenant:renamed:read", owner), owners(authority));
        assertFalse(owners(authority).containsKey("tenant:old:read"));
    }

    @Test void unknownAndConflictingOwnersNeverCreateAnImplicitRoutingFallback() throws Exception {
        var registry = configuration("tenant:owned:read", "1");
        assertTrue(owners(authority(registry, List.of())).isEmpty());
        var conflict = authority(registry, List.of(owner(registry), owner(registry)));
        var rejected = assertThrows(InvocationTargetException.class, () -> owners(conflict));
        assertInstanceOf(org.springframework.security.access.AccessDeniedException.class, rejected.getCause());
    }
    @Test void oldDelegationCannotAcquireANewWorkloadSourceAtAnyExecutionStage() {
        var registry=configuration("tenant:owned:read","1");
        var authority=authority(registry,List.of(owner(registry)));
        var now=Instant.parse("2026-10-31T00:00:00Z");
        var binding=new DelegationAuthority.Binding(1,"TENANT",1L,"tenant:owned:read","owned-object","1","1","a".repeat(64));
        var evidence=new DelegationAuthority.Evidence("{\"schemaVersion\":3,\"actions\":[],\"originalFactors\":[],\"boundWorkload\":\"registered-worker\"}","1",Instant.EPOCH,now.plusSeconds(60),now.plusSeconds(60));
        for(var stage:DelegationAuthority.Stage.values())
            assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authority.validate(List.of(binding),evidence,"registered-worker",stage));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->authority.validateDerived(List.of(binding),List.of(binding),evidence,"registered-worker"));
    }

    @Test void aLongerBudgetRequiresEveryOwnerAndAnExplicitTimeoutOnTheSameTransaction() {
        var now = Instant.parse("2026-10-31T00:00:00Z");
        var source = mock(DataSource.class);
        var differentSource = mock(DataSource.class);
        var bounded = mock(DelegationResourceResolver.class);
        when(bounded.usesOwningTransactionTimeout()).thenReturn(true);
        var standard = owner(configuration("tenant:other:read","1"));
        var nativeRead = new DelegationAuthority.Binding(1,"TENANT",1L,"tenant:owned:read","owned-object","1","1","a".repeat(64));
        var otherRead = new DelegationAuthority.Binding(1,"TENANT",1L,"tenant:other:read","owned-object","2","1","b".repeat(64));
        var owners = Map.of(nativeRead.action(), bounded, otherRead.action(), standard);
        var bindings = List.of(nativeRead);
        var defaultUntil = now.plusSeconds(1);
        var holder = mock(ConnectionHolder.class);
        TransactionSynchronizationManager.bindResource(source, holder);
        try {
            assertEquals(defaultUntil, JdbcDelegationCurrentAuthority.executionDeadline(bindings, owners, source, now));
            TransactionSynchronizationManager.setActualTransactionActive(true);
            assertEquals(defaultUntil, JdbcDelegationCurrentAuthority.executionDeadline(bindings, owners, source, now));
            when(holder.hasTimeout()).thenReturn(true);
            when(holder.getTimeToLiveInMillis()).thenReturn(9_321L);
            assertEquals(defaultUntil, JdbcDelegationCurrentAuthority.executionDeadline(bindings, owners, differentSource, now));
            assertEquals(defaultUntil, JdbcDelegationCurrentAuthority.executionDeadline(List.of(nativeRead,otherRead), owners, source, now));
            assertEquals(defaultUntil, JdbcDelegationCurrentAuthority.executionDeadline(bindings, Map.of(), source, now));
            assertEquals(now.plusMillis(9_321), JdbcDelegationCurrentAuthority.executionDeadline(bindings, owners, source, now));
            when(holder.getTimeToLiveInMillis()).thenReturn(180L);
            assertEquals(now.plusMillis(180), JdbcDelegationCurrentAuthority.executionDeadline(bindings, owners, source, now));
            when(holder.getTimeToLiveInMillis()).thenThrow(new TransactionTimedOutException("expired"));
            assertThrows(TransactionTimedOutException.class,
                    () -> JdbcDelegationCurrentAuthority.executionDeadline(bindings, owners, source, now));
        } finally {
            TransactionSynchronizationManager.unbindResource(source);
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test void onlyApplicableLegacyTotpFactsExpireAtTheirSignedBoundaryBeforeCommit() {
        var boundary = Instant.parse("2026-10-31T00:00:00Z");
        var observed = boundary.minusMillis(20);
        var sourceUntil = boundary.plusSeconds(30);
        var registry = configuration("tenant:owned:read", "1");
        var authority = authority(registry, List.of(owner(registry)));
        var bundle = new PolicyBundle(1, List.of(), registry, Set.of(), List.of());
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"1");
        assertEquals("RECENT", JdbcDelegationCurrentAuthority.currentTotpState("RECENT",boundary,observed));
        assertEquals("EXPIRED", JdbcDelegationCurrentAuthority.currentTotpState("RECENT",boundary,boundary));
        assertThrows(AccessDeniedException.class, () -> JdbcDelegationCurrentAuthority.currentTotpState("RECENT",null,observed));
        for (var name : List.of("recentTotp", "totpRecency")) {
            var field = new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT, name);
            var value = new PolicyModel.Text("RECENT");
            var request = new PolicyModel.Request("1",scope,scope,"tenant:owned:read","owned-object",true,Map.of(field,value),observed);
            var grant = new PolicyModel.Grant("g","s","1",scope,request.action(),request.resourceType(),
                    new PolicyModel.Equal(field,value),observed,sourceUntil);
            TransactionSynchronizationManager.initSynchronization();
            try {
                assertEquals(sourceUntil,authority.guardTotpDeadline(request,List.of(),bundle,boundary,sourceUntil));
                assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
                assertEquals(boundary,authority.guardTotpDeadline(request,List.of(grant),bundle,boundary,sourceUntil));
                var guards=TransactionSynchronizationManager.getSynchronizations();
                assertEquals(1,guards.size());
                assertThrows(AccessDeniedException.class, () -> guards.getFirst().beforeCommit(false));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }

}
