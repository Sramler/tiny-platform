package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcWorkloadSourceStore;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.PolicyReleaseCodec;
import com.tiny.platform.core.oauth.config.AuthenticationFreshnessPolicy;
import com.tiny.platform.core.oauth.security.pbac.JdbcDelegationCurrentAuthority;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.AuthorizationSourceProofReader;
import com.tiny.platform.identityaccess.application.port.DelegatedExecutionFacts;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

class NativeExportCheckpointDeadlineTest {
    private static final Instant START = Instant.parse("2026-12-04T00:00:00Z");
    private static final String ACTION = "platform:export:usage-row";
    private static final long ACTOR = 7;
    private static final UUID DELEGATION_ID = UUID.fromString("9ec74185-aefb-43dc-8356-79e0f55d0341");
    private static final PolicyModel.Constant ALL_ROWS = new PolicyModel.Constant(true);
    private static final PolicyModel.Condition NEEDS_RECENT_TOTP = new PolicyModel.Equal(
        new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT, "recentTotp"), new PolicyModel.Text("RECENT"));
    private final NativeExportDatasetCatalog.Definition dataset = new NativeExportDatasetCatalog().require("demo_export_usage", true);
    private final List<DelegationAuthority.Binding> bindings = List.of(new DelegationAuthority.Binding(
        ACTOR, "PLATFORM", null, ACTION, dataset.resource(), "41", "1", "b".repeat(64)));
    private final List<JdbcNativeExportRows.Row> page = List.of(new JdbcNativeExportRows.Row(41, 1,
        Map.of(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "id"), new PolicyModel.Text("41")), Map.of()));
    private final Clock clock = mock(Clock.class);
    private final Connection connection = mock(Connection.class);
    private final DelegationAuthority delegations = mock(DelegationAuthority.class);
    private NativeExportRowAuthority authority;
    private TransactionTemplate transaction;

    @BeforeEach void prepareCheckpoint() throws SQLException {
        when(clock.instant()).thenReturn(START);
        var source = mock(DataSource.class);
        when(source.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        when(connection.getTransactionIsolation()).thenReturn(Connection.TRANSACTION_READ_COMMITTED);
        var verificationQuery = mock(PreparedStatement.class);
        var noVerificationPolicy = mock(ResultSet.class);
        when(connection.prepareStatement(contains("FROM operation_verification_policy"))).thenReturn(verificationQuery);
        when(verificationQuery.executeQuery()).thenReturn(noVerificationPolicy);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        var operation = new OperationRegistry.Operation(ACTION, dataset.resource(),
            Set.of("export.native.platform.usage-row"), dataset.schema());
        var policy = new PolicyModel.Policy("allow-export", new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM, "platform"),
            ACTION, dataset.resource(), PolicyModel.Effect.ALLOW, ALL_ROWS, Set.of());
        var releases = mock(JdbcPolicyReleaseStore.class);
        when(releases.readActiveForExecution()).thenReturn(new PolicyRelease(1, List.of(policy), List.of()));
        authority = new NativeExportRowAuthority(AuthenticationFreshnessPolicy.defaults(), source, ZoneOffset.UTC,
            delegations, releases, new OperationRegistry(List.of(operation)), clock, records -> {});
    }

    @Test void batchCanReadRowsAndCommitAfterMoreThanOneSecondWhileItsAuthorityIsValid() throws SQLException {
        givenOriginalAuthority(30, 20, ALL_ROWS, "RECENT", START.plusSeconds(1));
        var result = transaction.execute(status -> authority.execute(DELEGATION_ID, bindings,
            DelegationAuthority.Stage.CHECKPOINT, dataset, ALL_ROWS, context -> {
                when(clock.instant()).thenReturn(START.plusSeconds(2));
                context.plan().requireFresh(clock.instant());
                return authority.verifyRows(context, page);
            }));
        assertEquals(page, result);
        verify(connection).commit();
    }

    @ParameterizedTest
    @CsvSource({"6,30", "30,6"})
    void reachingOriginalDelegationOrRowSourceExpiryDuringTheBatchRejectsRows(int delegationSeconds, int sourceSeconds)
            throws SQLException {
        givenOriginalAuthority(delegationSeconds, sourceSeconds);
        var reachedExpiry = new AtomicBoolean();
        assertThrows(AccessDeniedException.class, () -> transaction.execute(status -> authority.execute(
            DELEGATION_ID, bindings, DelegationAuthority.Stage.CHECKPOINT, dataset, ALL_ROWS, context -> {
                when(clock.instant()).thenReturn(START.plusSeconds(6).minusNanos(1));
                assertEquals(page, authority.verifyRows(context, page));
                when(clock.instant()).thenReturn(START.plusSeconds(6));
                reachedExpiry.set(true);
                return authority.verifyRows(context, page);
            })));
        assertTrue(reachedExpiry.get());
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @ParameterizedTest
    @CsvSource({"6,30", "30,6"})
    void reachingOriginalDelegationOrRowSourceExpiryAfterReadingPreventsCommit(int delegationSeconds, int sourceSeconds)
            throws SQLException {
        givenOriginalAuthority(delegationSeconds, sourceSeconds);
        var finishedReading = new AtomicBoolean();
        assertThrows(AccessDeniedException.class, () -> transaction.executeWithoutResult(status -> {
            assertEquals(page, authority.execute(DELEGATION_ID, bindings, DelegationAuthority.Stage.CHECKPOINT,
                dataset, ALL_ROWS, context -> authority.verifyRows(context, page)));
            when(clock.instant()).thenReturn(START.plusSeconds(6));
            finishedReading.set(true);
        }));
        assertTrue(finishedReading.get());
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test void rowPolicyRequiringRecentTotpExpiresAtTheOriginalFactorDeadline() throws SQLException {
        var totpUntil = START.plusSeconds(4);
        givenOriginalAuthority(30, 20, NEEDS_RECENT_TOTP, "RECENT", totpUntil);
        var readBeforeExpiry = new AtomicBoolean();
        assertThrows(AccessDeniedException.class, () -> transaction.executeWithoutResult(status -> {
            assertEquals(page, authority.execute(DELEGATION_ID, bindings, DelegationAuthority.Stage.CHECKPOINT,
                dataset, ALL_ROWS, context -> {
                    when(clock.instant()).thenReturn(totpUntil.minusNanos(1));
                    return authority.verifyRows(context, page);
                }));
            readBeforeExpiry.set(true);
            when(clock.instant()).thenReturn(totpUntil);
        }));
        assertTrue(readBeforeExpiry.get());
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test void rowPolicyRequiringRecentTotpWithNoOriginalFactorDeadlineRejectsBeforeReading() throws SQLException {
        givenOriginalAuthority(30, 20, NEEDS_RECENT_TOTP, "RECENT", null);
        assertThrows(AccessDeniedException.class, () -> transaction.execute(status -> authority.execute(
            DELEGATION_ID, bindings, DelegationAuthority.Stage.CHECKPOINT, dataset, ALL_ROWS, context -> {
                throw new AssertionError("A row batch cannot start with an unbounded RECENT claim");
            })));
        verify(connection).rollback();
    }

    private void givenOriginalAuthority(int delegationSeconds, int sourceSeconds) {
        givenOriginalAuthority(delegationSeconds, sourceSeconds, ALL_ROWS, "UNKNOWN", null);
    }

    private void givenOriginalAuthority(int delegationSeconds, int sourceSeconds, PolicyModel.Condition rowCondition,
            String totpState, Instant totpUntil) {
        var delegationUntil = START.plusSeconds(delegationSeconds);
        var credentialUntil = START.plusSeconds(60);
        var realm = new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL, null);
        var origin = new CredentialRealmProof.VerificationOrigin("1", Instant.EPOCH, "PLATFORM", null, null, "1", Instant.EPOCH);
        var password = new CredentialRealmProof(ACTOR, 1, 1, realm, "FACTOR_PASSWORD", START, origin);
        var factors = "RECENT".equals(totpState)
            ? List.of(password, new CredentialRealmProof(ACTOR, 2, 1, realm, "FACTOR_TOTP", START, origin))
            : List.of(password);
        var source = new AuthorizationSourceProofReader.Proof(1, 2, 3, ACTION,
            List.of(new AuthorizationSourceProofReader.Revision("ASSIGNMENT", "1", 1)),
            new String(new PolicyReleaseCodec().encodeCondition(rowCondition), StandardCharsets.UTF_8),
            START.minusSeconds(1), START.plusSeconds(sourceSeconds));
        var workload = new JdbcWorkloadSourceStore.Proof("54418b66-a043-4bd3-8df8-41351a63c2d8",
            NativeExportRowAuthority.WORKLOAD, 1, "c".repeat(64), "d".repeat(64), START.minusSeconds(60),
            credentialUntil, "d3cc11b6-0094-466e-a40f-eb51919020a5");
        var document = new JdbcDelegationCurrentAuthority.Document(4,
            List.of(new JdbcDelegationCurrentAuthority.ActionProof(ACTION, List.of(source))),
            totpState, totpUntil, NativeExportRowAuthority.WORKLOAD, factors, Map.of(), workload);
        var evidence = new DelegationAuthority.Evidence(JsonMapper.builder().findAndAddModules().build().writeValueAsString(document),
            "a".repeat(64), Instant.EPOCH, credentialUntil, delegationUntil);
        var facts = new DelegatedExecutionFacts.Facts(ACTOR, "PLATFORM", null, totpState,
            credentialUntil, delegationUntil, factors);
        when(delegations.revalidateAndReadFacts(DELEGATION_ID, bindings, NativeExportRowAuthority.WORKLOAD,
            DelegationAuthority.Stage.CHECKPOINT)).thenReturn(new DelegationAuthority.Verified(
                new DelegationAuthority.Delegation(DELEGATION_ID, bindings, evidence), facts));
    }
}
