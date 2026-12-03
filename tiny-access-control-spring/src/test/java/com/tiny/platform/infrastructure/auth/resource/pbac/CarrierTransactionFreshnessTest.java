package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.ExecutionContract;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyBundle;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class CarrierTransactionFreshnessTest {
    @org.junit.jupiter.api.BeforeEach void owningTransaction() {
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated("7","",List.of()));
    }
    @org.junit.jupiter.api.AfterEach void completeTransaction() {
        org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void expiredOwnedSnapshotIsDeniedBeforeConstructionWithoutRecompiling(long elapsedMillis) {
        Instant deadline = Instant.parse("2026-10-10T01:00:00Z");
        var registry = mock(OperationRegistry.class);
        var release = mock(PolicyRelease.class);
        var bundle = mock(PolicyBundle.class);
        var transaction = new CarrierTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class), registry,
                Clock.fixed(deadline.plusMillis(elapsedMillis), ZoneOffset.UTC), ZoneOffset.UTC,
                Duration.ofMinutes(5), record -> { throw new AssertionError("Expired source cannot be allowed"); });
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7L, 11L, com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION, false, "view", release, bundle,
                new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "11"), List.of(), Map.of(), deadline);
        assertThatThrownBy(() -> transaction.authorize(context, "view", "12", Map.of(), Map.of()))
                .isInstanceOf(AccessDeniedException.class).hasMessage("Carrier authorization expired");
        verifyNoInteractions(release, bundle, registry);
    }
    @org.junit.jupiter.api.Test
    void repeatedObjectChecksReuseTheSameOwnedBundleWithoutRecompilingTheRelease() {
        Instant now = Instant.parse("2026-10-10T01:00:00Z");
        var registry = new OperationRegistry(List.of(new OperationRegistry.Operation(
                com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"view"),
                com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION.resource(false),
                Set.of(com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION.point("view")), com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireExecutionPoint("api-endpoint.create").attributeSchema())));
        var release = mock(PolicyRelease.class);
        when(release.epoch()).thenReturn(1L);
        var bundle = spy(new PolicyBundle(1, List.of(), registry, Set.of(), List.of()));
        var audited = new ArrayList<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>();
        var transaction = new CarrierTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class), registry, Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC,
                Duration.ofMinutes(5), audited::add);
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7L, 11L, com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION, false, "view", release, bundle,
                new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "11"), List.of(), Map.of(), now.plusSeconds(1));
        for (String target : List.of("12", "13")) {
            assertThatThrownBy(() -> transaction.authorize(context, "view", target, Map.of(), Map.of()))
                    .isInstanceOf(org.springframework.security.authorization.AuthorizationDeniedException.class);
        }
        verify(release, never()).compile(any(), any());
        verify(bundle, times(2)).candidates(any());
        org.assertj.core.api.Assertions.assertThat(audited).hasSize(2);
        var nextRelease = mock(PolicyRelease.class);
        when(nextRelease.epoch()).thenReturn(2L);
        var nextBundle = spy(new PolicyBundle(2, List.of(), registry, Set.of(), List.of()));
        var nextContext = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7L, 11L,
                com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION, false, "view",
                nextRelease, nextBundle, context.scope(), List.of(), Map.of(), now.plusSeconds(1));
        assertThatThrownBy(() -> transaction.authorize(nextContext, "view", "14", Map.of(), Map.of()))
                .isInstanceOf(org.springframework.security.authorization.AuthorizationDeniedException.class);
        verify(bundle, times(2)).candidates(any());
        verify(nextBundle).candidates(any());
        verify(nextRelease, never()).compile(any(), any());
        org.assertj.core.api.Assertions.assertThat(audited.getLast().policyEpoch()).isEqualTo(2L);
    }

    @org.junit.jupiter.api.Test
    void sharedBundleStillAllowsOnlyTheCurrentAuthorizedObjectAndAuditsEachDecision() {
        Instant now = Instant.parse("2026-10-10T01:00:00Z");
        var kind = com.tiny.platform.accesscontrol.domain.model.CarrierKind.UI_ACTION;
        var registry = ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.forExecutionPoints(java.util.Set.of("api-endpoint.batch-delete","api-endpoint.create","api-endpoint.delete","api-endpoint.edit","api-endpoint.edit-read","api-endpoint.list","api-endpoint.requirements.change","api-endpoint.requirements.view","api-endpoint.view","ui-action.batch-delete","ui-action.create","ui-action.delete","ui-action.edit","ui-action.edit-read","ui-action.list","ui-action.requirements.change","ui-action.requirements.view","ui-action.view")),com.tiny.platform.testsupport.OperationConfigurationFixture.load());
        var scope = new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT, "11");
        var condition = new PolicyModel.Equal(
                (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,("id"))),
                new PolicyModel.Text("12"));
        var policy = new PolicyModel.Policy("only-object-12", scope, kind.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"view"),
                kind.resource(false), PolicyModel.Effect.ALLOW, condition, Set.of());
        var bundle = new PolicyBundle(1, List.of(policy), registry, Set.of(), List.of());
        var grant = new PolicyModel.Grant("grant", "source", "7", scope, kind.action(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),"view"),
                kind.resource(false), new PolicyModel.Constant(true), now.minusSeconds(1), now.plusSeconds(30));
        var release = mock(PolicyRelease.class);
        when(release.epoch()).thenReturn(1L);
        var audited = new ArrayList<com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord>();
        var transaction = new CarrierTransaction(mock(DataSource.class), mock(PlatformTransactionManager.class),
                mock(JdbcPolicyReleaseStore.class), registry, Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC,
                Duration.ofMinutes(5), audited::add);
        var context = new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),7L, 11L, kind, false, "view", release, bundle,
                scope, List.of(grant), Map.of(), now.plusSeconds(30));

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> transaction.authorize(context, "view", "12", Map.of("id", "12"), Map.of()));
        assertThatThrownBy(() -> transaction.authorize(context, "view", "13", Map.of("id", "13"), Map.of()))
                .isInstanceOf(org.springframework.security.authorization.AuthorizationDeniedException.class);
        org.assertj.core.api.Assertions.assertThat(audited).hasSize(2);
        org.assertj.core.api.Assertions.assertThat(audited.get(0).invocation().resourceId()).isEqualTo("12");
        org.assertj.core.api.Assertions.assertThat(audited.get(0).decision().outcome()).isEqualTo(PolicyModel.Outcome.ALLOW);
        org.assertj.core.api.Assertions.assertThat(audited.get(1).invocation().resourceId()).isEqualTo("13");
        org.assertj.core.api.Assertions.assertThat(audited.get(1).decision().outcome()).isEqualTo(PolicyModel.Outcome.NOT_APPLICABLE);
        verify(release, never()).compile(any(), any());
    }

}
