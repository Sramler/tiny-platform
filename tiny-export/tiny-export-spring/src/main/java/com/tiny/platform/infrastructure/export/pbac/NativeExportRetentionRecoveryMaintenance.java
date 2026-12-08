package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.application.port.RegisteredWorkloadCredentialVerifier;
import com.tiny.platform.infrastructure.export.demo.NativeDemoCleanupRecoveryMaintenance;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Offline maintenance adapter using the existing reviewed cleanup and mandatory audit contract. */
public final class NativeExportRetentionRecoveryMaintenance {
    private final NativeExportTechnicalOperations technical;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public NativeExportRetentionRecoveryMaintenance(DataSource source, PlatformTransactionManager manager,
            OperationRegistry registry, RegisteredWorkloadCredentialVerifier credentials, Clock clock, ZoneId zone,
            ObjectMapper mapper, NativeDemoCleanupRecoveryMaintenance.BoundAudit audit) {
        NativeDemoCleanupRecoveryMaintenance.requireWiring(source, manager, audit);
        this.jdbc = new JdbcTemplate(source);
        this.mapper = Objects.requireNonNull(mapper);
        var policies = new JdbcPolicyReleaseStore(source, registry, Set.of(), manager);
        technical = new NativeExportTechnicalOperations(source, manager, credentials, policies, registry, clock,
                zone, audit, ignored -> { throw new IllegalStateException("Recovery does not execute physical retention"); });
    }

    public NativeExportRetentionRecovery.Receipt recover(NativeExportRetentionRecovery.Command command,
            NativeDemoCleanupRecoveryMaintenance.Review review, Runnable fence, Instant deadline, boolean rollback) {
        return recover(command, review, fence, deadline, rollback, false);
    }

    public NativeExportRetentionRecovery.Receipt disposeTestArtifact(NativeExportRetentionRecovery.Command command,
            NativeDemoCleanupRecoveryMaintenance.Review review, Runnable fence, Instant deadline, boolean rollback) {
        return recover(command, review, fence, deadline, rollback, true);
    }

    private NativeExportRetentionRecovery.Receipt recover(NativeExportRetentionRecovery.Command command,
            NativeDemoCleanupRecoveryMaintenance.Review review, Runnable fence, Instant deadline,
            boolean rollback, boolean disposeTest) {
        Objects.requireNonNull(review);
        Objects.requireNonNull(fence).run();
        var result = new AtomicReference<NativeExportRetentionRecovery.Receipt>();
        technical.recoverRetention(command, fence, deadline, rollback, disposeTest, receipt -> {
            jdbc.update("""
                    INSERT INTO pbac_export_retention_recovery_receipt
                      (command_id,job_id,operator_identity,ticket,target_sha256,runtime_sha256,plan_sha256,result_document)
                    VALUES (?,?,?,?,?,?,?,CAST(? AS JSON))
                    """, command.commandId().toString(), command.jobId().toString(), review.operatorIdentity(),
                    review.ticket(), review.targetSha256(), review.runtimeSha256(), review.planSha256(),
                    mapper.writeValueAsString(receipt));
            result.set(receipt);
        });
        return Objects.requireNonNull(result.get());
    }
}
