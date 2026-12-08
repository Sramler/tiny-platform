package com.tiny.platform.infrastructure.export.pbac;

import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A recovery changes only the retention diagnostic for the reviewed physical generation. */
public final class NativeExportRetentionRecovery {
    public record Command(UUID commandId, UUID jobId, String status, UUID delegationId, String inputHash,
                          UUID leaseOwner, long leaseToken, long retentionRevision) {
        public Command {
            Objects.requireNonNull(commandId);
            Objects.requireNonNull(jobId);
            Objects.requireNonNull(delegationId);
            if (inputHash == null || !inputHash.matches("[a-f0-9]{64}") || retentionRevision < ("PUBLISHED".equals(status) ? 0 : 1) || leaseToken < 0
                    || !"PENDING".equals(status) && !"RUNNING".equals(status) && !"PUBLISHED".equals(status)
                    && !"FAILED".equals(status) && !"EXPIRED".equals(status)) {
                throw new IllegalArgumentException("Exact export recovery target required");
            }
        }

        String verb() {
            return switch (status) {
                case "PENDING" -> "expire";
                case "RUNNING" -> "fail";
                case "PUBLISHED" -> "retire";
                default -> "cleanup";
            };
        }
    }

    public record Receipt(Command command, long nextRetentionRevision, String sourceId,
                          Long sourceGeneration, String sourceDefinitionSha256, long releaseEpoch, boolean reviewedTestDisposal) {
        public Receipt(Command command, long nextRetentionRevision, String sourceId, Long sourceGeneration,
                       String sourceDefinitionSha256, long releaseEpoch) {
            this(command, nextRetentionRevision, sourceId, sourceGeneration, sourceDefinitionSha256, releaseEpoch, false);
        }
    }

    static final String REVIEWED_TEST_DISPOSAL = """
        EXISTS (SELECT 1 FROM pbac_export_retention_recovery_receipt receipt
                WHERE receipt.job_id=pbac_export_job.id
                  AND JSON_UNQUOTE(JSON_EXTRACT(receipt.result_document,'$.reviewedTestDisposal'))='true'
                  AND JSON_UNQUOTE(JSON_EXTRACT(receipt.result_document,'$.command.leaseToken'))=CAST(pbac_export_job.lease_token AS CHAR)
                  AND JSON_UNQUOTE(JSON_EXTRACT(receipt.result_document,'$.command.inputHash'))=pbac_export_job.input_hash)
        """;

    static long retireReviewedTestHeld(JdbcTemplate jdbc, Command command) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !"PUBLISHED".equals(command.status())) {
            throw new IllegalStateException("Owning reviewed published export transaction required");
        }
        int changed = jdbc.update("""
                UPDATE pbac_export_job
                SET status='EXPIRED', retention_revision=retention_revision+1
                WHERE id=? AND status='PUBLISHED' AND lease_owner IS NULL AND lease_until IS NULL
                  AND scope_type='PLATFORM' AND scope_id IS NULL AND retention_blocked=FALSE
                  AND delegation_id=? AND input_hash=? AND lease_token=? AND retention_revision=?
                  AND storage_reservation_bytes>0
                """, command.jobId().toString(), command.delegationId().toString(), command.inputHash(),
                command.leaseToken(), command.retentionRevision());
        if (changed != 1) throw new AccessDeniedException("Exact published test export changed");
        jdbc.update("UPDATE pbac_export_download SET status='EXPIRED',verification_document=NULL,verified_until=NULL WHERE job_id=?",
                command.jobId().toString());
        return Math.addExact(command.retentionRevision(), 1);
    }

    static long restoreHeld(JdbcTemplate jdbc, Command command) {
        return restoreHeld(jdbc, command, false);
    }

    static long restoreSystemFailureHeld(JdbcTemplate jdbc, Command command) {
        if (!"RUNNING".equals(command.status()) && !"FAILED".equals(command.status())) {
            throw new AccessDeniedException("Exact unpublished failed export required");
        }
        return restoreHeld(jdbc, command, true);
    }

    private static long restoreHeld(JdbcTemplate jdbc, Command command, boolean systemFailure) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Owning export technical transaction required");
        }
        long next = Math.addExact(command.retentionRevision(), 1);
        int changed = jdbc.update("""
                UPDATE pbac_export_job
                SET retention_blocked=FALSE,retention_revision=retention_revision+1,
                    retention_reason=NULL,retention_next_at=NULL
                WHERE id=? AND status=? AND delegation_id=? AND input_hash=? AND lease_owner <=> ?
                  AND lease_token=? AND retention_revision=? AND retention_blocked=TRUE
                """ + (systemFailure ? " AND retention_reason='CURRENT_AUTHORIZATION_REJECTED' AND storage_reservation_bytes>0" : ""),
                command.jobId().toString(), command.status(), command.delegationId().toString(),
                command.inputHash(), command.leaseOwner() == null ? null : command.leaseOwner().toString(),
                command.leaseToken(), command.retentionRevision());
        if (changed != 1) throw new AccessDeniedException("Exact blocked export retention phase changed");
        return next;
    }

    private NativeExportRetentionRecovery() {}
}
