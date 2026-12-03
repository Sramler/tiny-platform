package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Observes a failed physical phase after its owning transaction has rolled back. */
final class NativeExportPhaseDiagnostics {
    enum Phase {
        DISPATCH("dispatch"), RETENTION("retention");

        final String prefix;
        Phase(String prefix) { this.prefix = prefix; }

        String due() {
            return prefix + "_blocked=FALSE AND (" + prefix + "_next_at IS NULL OR " + prefix + "_next_at<=?)";
        }
    }

    @FunctionalInterface
    interface Work { void run() throws Exception; }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final ZoneId zone;

    NativeExportPhaseDiagnostics(DataSource source, PlatformTransactionManager manager, Clock clock, ZoneId zone) {
        jdbc = new JdbcTemplate(source);
        jdbc.setQueryTimeout(5);
        transaction = new TransactionTemplate(manager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transaction.setTimeout(5);
        this.clock = clock;
        this.zone = zone;
    }

    boolean attempt(UUID id, Phase phase, Set<String> states, String owner, long epoch, Work work) throws Exception {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Export phase must own its transaction");
        }
        String prefix = phase.prefix;
        var rows = jdbc.queryForList("SELECT status,command_id,subject_id,scope_type,scope_id,delegation_id,input_hash,"
                + "lease_owner,lease_token,lease_until,authority_until,expires_at,storage_reservation_bytes,"
                + prefix + "_revision AS diagnostic_revision"
                + " FROM pbac_export_job WHERE id=? AND " + phase.due(), id.toString(), now());
        if (rows.isEmpty()) return false;
        var observed = rows.getFirst();
        if (!states.contains(observed.get("status"))
                || !Objects.equals(owner, Objects.toString(observed.get("lease_owner"), null))
                || ((Number) observed.get("lease_token")).longValue() != epoch) return false;
        try {
            work.run();
            return true;
        } catch (Exception failure) {
            if (TransactionSynchronizationManager.isActualTransactionActive()) throw failure;
            String reason = denial(failure, Objects.toString(observed.get("delegation_id"), null));
            var nextAt = reason == null ? now().plusSeconds(30) : null;
            String sql = "UPDATE pbac_export_job SET " + prefix + "_revision=" + prefix + "_revision+1,"
                    + prefix + "_blocked=?," + prefix + "_reason=?," + prefix + "_next_at=?"
                    + " WHERE id=? AND status=? AND command_id=? AND subject_id=? AND scope_type=? AND scope_id <=> ?"
                    + " AND delegation_id <=> ? AND input_hash=? AND lease_owner <=> ? AND lease_token=?"
                    + " AND lease_until <=> ? AND authority_until <=> ? AND expires_at=?"
                    + " AND storage_reservation_bytes=? AND " + prefix + "_revision=? AND " + prefix + "_blocked=FALSE";
            try {
                transaction.executeWithoutResult(status -> jdbc.update(sql, reason != null,
                        reason == null ? "TRANSIENT_EXECUTION_FAILURE" : reason, nextAt, id.toString(),
                        observed.get("status"), observed.get("command_id"), observed.get("subject_id"), observed.get("scope_type"), observed.get("scope_id"),
                        observed.get("delegation_id"), observed.get("input_hash"), observed.get("lease_owner"),
                        observed.get("lease_token"), observed.get("lease_until"), observed.get("authority_until"),
                        observed.get("expires_at"), observed.get("storage_reservation_bytes"), observed.get("diagnostic_revision")));
            } catch (RuntimeException diagnosticFailure) {
                failure.addSuppressed(diagnosticFailure);
            }
            throw failure;
        }
    }

    void requireDueHeld(UUID id, Phase phase) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Held export job transaction required");
        }
        if (jdbc.queryForList("SELECT id FROM pbac_export_job WHERE id=? AND " + phase.due() + " FOR UPDATE",
                String.class, id.toString(), now()).size() != 1) {
            throw new IllegalStateException("Current export phase is blocked or not due");
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), zone);
    }

    static String denial(Throwable failure, String delegationId) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        String denial = null;
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof DataAccessException || cause instanceof TransactionException || cause instanceof SQLException) return null;
            if (cause instanceof DelegationAuthority.OriginalDelegationExpired expired
                    && expired.delegationId().toString().equals(delegationId)) {
                denial = "ORIGINAL_DELEGATION_EXPIRED";
            } else if (cause instanceof DelegationAuthority.OriginalDelegationUnavailable unavailable
                    && unavailable.delegationId().toString().equals(delegationId)) {
                denial = "ORIGINAL_DELEGATION_" + unavailable.reason().name();
            } else if (denial == null && (cause instanceof AccessDeniedException
                    || cause instanceof AuthorizationRejected || cause instanceof VerifiedCredentialContext.Rejected)) {
                denial = "CURRENT_AUTHORIZATION_REJECTED";
            }
        }
        return denial;
    }
}
