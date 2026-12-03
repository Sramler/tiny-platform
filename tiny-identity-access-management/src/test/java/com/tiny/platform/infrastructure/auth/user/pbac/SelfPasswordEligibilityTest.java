package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SelfPasswordEligibilityTest {
    @AfterEach void clearScope() { TenantContext.clear(); }

    @ParameterizedTest
    @ValueSource(strings = {"PLATFORM", "TENANT"})
    void ownPasswordEligibilityRequiresChangeSourceAndMatchingOriginalCredential(String type) {
        var now = Instant.parse("2026-11-23T10:00:00Z");
        Long tenant = "TENANT".equals(type) ? 2L : null;
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.valueOf(type), tenant == null ? "platform" : tenant.toString());
        TenantContext.setActiveScopeType(type); TenantContext.setActiveTenantId(tenant); TenantContext.setActiveScopeId(tenant);
        var source = mock(DataSource.class);
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var authority = spy(new NativeIdentityAuthority(source, mock(PlatformTransactionManager.class),
                new JdbcPolicyReleaseStore(source, registry, Set.of()), registry, Clock.fixed(now,ZoneOffset.UTC),
                ZoneOffset.UTC, Duration.ofMinutes(5), records -> fail("Preview must not execute the change")));
        var passwords = new JdbcNativeIdentityPasswords(source, authority, ZoneOffset.UTC,
                ignored -> fail("No encoding on read"), (raw,encoded) -> fail("No secret checking on read"),
                m -> fail("No mutation"), m -> fail("No invalidation"));
        String point = tenant == null ? "identity.platform.self.password" : "identity.self.password";
        String read = registry.requireExecutionPoint(point + ".read").action();
        String change = registry.requireExecutionPoint(point + ".change").action();
        var credential = new NativeIdentityCommands.CredentialView("5","31","3","GLOBAL","ACTIVE",true);
        // The read fence returns an already authorized credential. Run the actual optional action on
        // its object snapshot; only the authority storage/transaction boundaries are supplied here.
        doReturn(credential).when(authority).execute(eq(Set.of(read)), any());
        var ownsCredential = new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,
                "ownedBySubject"), new PolicyModel.Flag(true));
        var grant = new PolicyModel.Grant("grant", "role", "5", scope, change, "native-identity",
                ownsCredential, now.minusSeconds(60), now.plusSeconds(60));
        var release = new PolicyRelease(1, List.of(new PolicyModel.Policy("allow", scope, change,
                "native-identity", PolicyModel.Effect.ALLOW, ownsCredential, Set.of())), List.of());
        var hasChange = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(call -> {
            if (!hasChange.get()) throw new AccessDeniedException("No change source");
            var context = authority.new Context(5, tenant, type, scope, release, release.compile(registry, Set.of()),
                    List.of(grant), now.plusSeconds(60));
            return call.<java.util.function.Function<NativeIdentityAuthority.Context,Boolean>>getArgument(1).apply(context);
        }).when(authority).execute(eq(Set.of(change)), any());

        TransactionSynchronizationManager.initSynchronization();
        try {
            try (var proof = bindPassword(type,tenant,now,3)) {
                assertTrue(passwords.readOwn().canChangePassword());
                hasChange.set(false);
                var readOnly = passwords.readOwn();
                assertEquals(credential, readOnly.credential());
                assertFalse(readOnly.canChangePassword());
            }
            try (var proof = bindPassword(type,tenant,now,2)) {
                hasChange.set(true);
                assertFalse(passwords.readOwn().canChangePassword());
            }
            verify(authority, times(2)).execute(eq(Set.of(change)), any());
            verifyNoInteractions(source);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
    private static VerifiedCredentialContext.Scope bindPassword(String type, Long tenant, Instant now, long generation) {
        var origin = new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,type,tenant,tenant,"1",Instant.EPOCH);
        var factor = new CredentialRealmProof(5,31,generation,new CredentialRealmProof.Realm(
                CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now,origin);
        return VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(5,tenant,type,tenant,"a".repeat(64),
                Instant.EPOCH,now.plusSeconds(60),now.plusSeconds(60),List.of(factor),VerifiedCredentialContext.Kind.REQUEST));
    }
}
