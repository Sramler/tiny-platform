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
            if (inputHash == null || !inputHash.matches("[a-f0-9]{64}") || retentionRevision < 1 || leaseToken < 0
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
                          long sourceGeneration, String sourceDefinitionSha256, long releaseEpoch) {}

    static long restoreHeld(JdbcTemplate jdbc, Command command) {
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
                """, command.jobId().toString(), command.status(), command.delegationId().toString(),
                command.inputHash(), command.leaseOwner() == null ? null : command.leaseOwner().toString(),
                command.leaseToken(), command.retentionRevision());
        if (changed != 1) throw new AccessDeniedException("Exact blocked export retention phase changed");
        return next;
    }

    private NativeExportRetentionRecovery() {}
}
