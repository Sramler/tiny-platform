package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority.OriginalDelegationUnavailable;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeExportPhaseDiagnosticsTest {
    private static final Clock CLOCK = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);

    @Test
    void downloadReceiptDistinguishesReuseFromAuthorityAndConservativelyReadsLegacyReceipts() {
        var reuseUntil = Instant.EPOCH.plusSeconds(1);
        var authorityUntil = Instant.EPOCH.plusSeconds(5);
        assertEquals(reuseUntil, NativeExportArtifactAuthorization.receiptAuthorityUntil(
                Map.of("version", 1), reuseUntil));
        assertEquals(authorityUntil, NativeExportArtifactAuthorization.receiptAuthorityUntil(
                Map.of("version", 2, "authorityUntil", authorityUntil.toString()), reuseUntil));
        assertThrows(IllegalStateException.class, () -> NativeExportArtifactAuthorization.receiptAuthorityUntil(
                Map.of("version", 2, "authorityUntil", Instant.EPOCH.toString()), reuseUntil));
    }

    @Test
    void decisionAuditStoresEveryRowInOneStatementOnTheOwningTransaction() throws Exception {
        var source = mock(DataSource.class);
        var connection = mock(java.sql.Connection.class);
        var statement = mock(java.sql.PreparedStatement.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(statement);
        when(statement.executeUpdate()).thenReturn(2);

        var audit = new NativeExportDecisionAudit(source, new tools.jackson.databind.ObjectMapper());
        var scope = new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope(
                com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM, "platform");
        var decision = new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(
                com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.ALLOW, "allowed", Set.of(), Set.of(), Set.of());
        var records = List.of(
                new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord(
                        new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation("export.native.platform.usage-row", "11"),
                        "7", scope, decision, 3, Instant.EPOCH),
                new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuditRecord(
                        new com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.Invocation("export.native.platform.usage-row", "12"),
                        "7", scope, decision, 3, Instant.EPOCH));
        assertThrows(IllegalStateException.class, () -> audit.accept(records));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.executeWithoutResult(status -> {
            audit.accept(records);
            status.setRollbackOnly();
        });
        verify(source).getConnection();
        verify(connection).prepareStatement(argThat(sql -> sql.indexOf("('PBAC_DECISION'") != sql.lastIndexOf("('PBAC_DECISION'")));
        verify(statement).executeUpdate();
        verify(statement).setString(eq(6), contains("\"target\":\"11\""));
        verify(statement).setString(eq(14), contains("\"target\":\"12\""));
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test
    void systemDisposalRequiresExactFailedJobOrMatchingRunningLease() {
        var owner = UUID.randomUUID();
        var running = failureJob("RUNNING", owner, Instant.EPOCH.plusSeconds(1), null);
        NativeExportTechnicalOperations.validateFailureDisposal(running, "fail", owner, 4, false, Instant.EPOCH);
        NativeExportTechnicalOperations.validateFailureDisposal(running, "fail", owner, 4, true, Instant.EPOCH.plusSeconds(1));
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () ->
                NativeExportTechnicalOperations.validateFailureDisposal(running, "fail", owner, 4, true, Instant.EPOCH));
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () ->
                NativeExportTechnicalOperations.validateFailureDisposal(running, "fail", UUID.randomUUID(), 4, false, Instant.EPOCH));

        var failed = failureJob("FAILED", owner, null, null);
        NativeExportTechnicalOperations.validateFailureDisposal(failed, "cleanup", null, 4, false, Instant.EPOCH);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () ->
                NativeExportTechnicalOperations.validateFailureDisposal(failed, "cleanup", null, 3, false, Instant.EPOCH));
        var published = failureJob("PUBLISHED", owner, null, "a".repeat(64));
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () ->
                NativeExportTechnicalOperations.validateFailureDisposal(published, "cleanup", null, 4, false, Instant.EPOCH));
    }

    private static JdbcNativeExportJobs.Job failureJob(String status, UUID owner, Instant lease, String manifest) {
        return new JdbcNativeExportJobs.Job(UUID.randomUUID(), UUID.randomUUID(), 1L, "PLATFORM", null,
                "{}", "a".repeat(64), "{}", "b".repeat(64), UUID.randomUUID(), status, owner, 4, lease,
                Instant.EPOCH, null, null, null, manifest, 0, Instant.MAX);
    }

    @Test
    void reviewedRecoveryOnlyClearsTheExactRetentionDiagnostic() {
        var jdbc = mock(JdbcTemplate.class);
        var command = new NativeExportRetentionRecovery.Command(UUID.randomUUID(), UUID.randomUUID(),
                "RUNNING", UUID.randomUUID(), "a".repeat(64), UUID.randomUUID(), 4, 7);
        assertThrows(IllegalStateException.class, () -> NativeExportRetentionRecovery.restoreHeld(jdbc, command));
        verifyNoInteractions(jdbc);
        when(jdbc.update(anyString(), any(Object[].class))).thenAnswer(call -> {
            String sql = call.getArgument(0);
            assertTrue(sql.contains("retention_revision=? AND retention_blocked=TRUE"));
            assertTrue(sql.contains("delegation_id=? AND input_hash=? AND lease_owner <=> ?"));
            assertFalse(sql.substring(0, sql.indexOf("WHERE")).contains("dispatch_"));
            assertEquals(command.leaseToken(), call.<Long>getArgument(6).longValue());
            return 1;
        });
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertEquals(8, NativeExportRetentionRecovery.restoreHeld(jdbc, command));
            doReturn(0).when(jdbc).update(anyString(), any(Object[].class));
            assertThrows(org.springframework.security.access.AccessDeniedException.class,
                    () -> NativeExportRetentionRecovery.restoreHeld(jdbc, command));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void staleRetentionScanDoesNotRunAgainstTheReplacementPhase() throws Exception {
        var source = mock(DataSource.class);
        var row = Map.<String, Object>of("status", "EXPIRED", "lease_token", 0L);
        try (var ignored = mockConstruction(JdbcTemplate.class, (jdbc, context) ->
                when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(row)))) {
            var diagnostics = new NativeExportPhaseDiagnostics(source, new DataSourceTransactionManager(source), CLOCK, ZoneOffset.UTC);
            assertFalse(diagnostics.attempt(UUID.randomUUID(), NativeExportPhaseDiagnostics.Phase.RETENTION,
                    Set.of("PENDING"), null, 0, () -> fail("Stale phase must not execute")));
            verifyNoInteractions(source);
        }
    }

    @Test
    void transactionBudgetTimeoutDoesNotBlockOriginalAuthority() {
        var original = UUID.randomUUID().toString();
        assertNull(NativeExportPhaseDiagnostics.denial(
            new org.springframework.transaction.TransactionTimedOutException("Delegated execution exceeded its transaction budget"), original));
        assertEquals("CURRENT_AUTHORIZATION_REJECTED", NativeExportPhaseDiagnostics.denial(
            new org.springframework.security.access.AccessDeniedException("Source expired"), original));
    }

    @Test
    void originalClaimDenialPersistsOnlyTheDispatchDiagnosticAfterRollback() throws Exception {
        var source = mock(DataSource.class);
        var connection = mock(java.sql.Connection.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        var original = UUID.randomUUID();
        var rejection = new OriginalDelegationUnavailable(original, OriginalDelegationUnavailable.Reason.NOT_FOUND);
        var row = Map.<String, Object>of("status", "PENDING", "lease_token", 0L, "delegation_id", original.toString(), "diagnostic_revision", 7L);
        try (var jdbc = mockConstruction(JdbcTemplate.class, (mock, context) -> {
            when(mock.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(row));
            when(mock.update(anyString(), any(Object[].class))).thenAnswer(call -> {
                assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
                String sql = call.getArgument(0);
                assertTrue(sql.contains("dispatch_revision=? AND dispatch_blocked=FALSE"));
                assertTrue(sql.contains("lease_token=? AND lease_until <=> ?"));
                assertFalse(sql.contains("retention_"));
                assertEquals(true, call.getArgument(1));
                assertEquals("ORIGINAL_DELEGATION_NOT_FOUND", call.getArgument(2));
                assertNull(call.getArgument(3));
                return 0;
            });
        })) {
            var diagnostics = new NativeExportPhaseDiagnostics(source, new DataSourceTransactionManager(source), CLOCK, ZoneOffset.UTC);
            assertSame(rejection, assertThrows(OriginalDelegationUnavailable.class, () ->
                    diagnostics.attempt(UUID.randomUUID(), NativeExportPhaseDiagnostics.Phase.DISPATCH,
                            Set.of("PENDING"), null, 0, () -> { throw rejection; })));
            verify(jdbc.constructed().getFirst()).update(anyString(), any(Object[].class));
            verify(connection).commit();
        }
    }
}
