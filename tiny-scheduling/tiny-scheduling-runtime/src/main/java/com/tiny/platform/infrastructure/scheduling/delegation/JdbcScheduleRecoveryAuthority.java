package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.infrastructure.scheduling.service.ScheduleRecoveryAuthority;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** No authenticated request, new capture, lifetime extension, or substitute source is used. */
public final class JdbcScheduleRecoveryAuthority implements ScheduleRecoveryAuthority {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final DelegationAuthority authority;
    private final SchedulingGraphDelegation graphs;
    private final String workload;
    public JdbcScheduleRecoveryAuthority(DataSource source, PlatformTransactionManager manager,
            DelegationAuthority authority, SchedulingInstanceResourceResolver resources, String workload) {
        jdbc = new JdbcTemplate(Objects.requireNonNull(source)); jdbc.setQueryTimeout(5);
        transaction = new TransactionTemplate(Objects.requireNonNull(manager));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setTimeout(10);
        this.authority = Objects.requireNonNull(authority);
        graphs = new SchedulingGraphDelegation(source, Objects.requireNonNull(resources));
        if (workload == null || workload.isBlank()) throw new IllegalArgumentException("Registered workload required");
        this.workload = workload;
    }
    @Override public void recover(Definition expected, Runnable missingProjection) {
        Objects.requireNonNull(expected); Objects.requireNonNull(missingProjection);
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Recovery requires its own complete transaction");
        transaction.executeWithoutResult(status -> {
            requireCurrent(expected);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { missingProjection.run(); }
            });
        });
    }
    @Override public void requireCurrent(Definition expected) {
        Objects.requireNonNull(expected);
        if(!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Schedule reconciliation requires current transaction");
            var definitions = jdbc.queryForList("SELECT enabled,cron_expression,cron_timezone,fixed_rate_seconds,misfire_strategy FROM scheduling_chain WHERE id=? AND tenant_id <=> ? FOR UPDATE", expected.chainId(), expected.tenantId());
            if (definitions.size() != 1) throw new SecurityException("Exact recovery definition missing");
            var row = definitions.getFirst();
            boolean enabled = Boolean.TRUE.equals(row.get("enabled")) || row.get("enabled") instanceof Number n && n.intValue() == 1;
            Integer rate = row.get("fixed_rate_seconds") == null ? null : ((Number) row.get("fixed_rate_seconds")).intValue();
            if (!enabled || !Objects.equals(expected.cron(), row.get("cron_expression"))
                    || !Objects.equals(expected.timezone(), row.get("cron_timezone"))
                    || !Objects.equals(expected.fixedRateSeconds(), rate)
                    || !Objects.equals(expected.misfireStrategy(), row.get("misfire_strategy")))
                throw new SecurityException("Recovery definition changed");
            var versions = jdbc.queryForList("SELECT id FROM scheduling_chain_version WHERE chain_id=? AND tenant_id <=> ? AND status='ACTIVE' AND activated_at IS NOT NULL AND published_body_revision IS NOT NULL ORDER BY id FOR UPDATE", expected.chainId(), expected.tenantId());
            if (versions.size() != 1) throw new SecurityException("One fixed published version required");
            long version = ((Number) versions.getFirst().get("id")).longValue();
            var activations = jdbc.queryForList("SELECT subject_id,version_id,delegation_id FROM scheduling_chain_schedule_authorization WHERE chain_id=? FOR UPDATE", expected.chainId());
            if (activations.size() != 1 || ((Number) activations.getFirst().get("version_id")).longValue() != version)
                throw new SecurityException("Original automatic consent missing");
            var activation = activations.getFirst();
            long actor = ((Number) activation.get("subject_id")).longValue();
            UUID originalId;
            try { originalId=UUID.fromString(activation.get("delegation_id").toString()); }
            catch (IllegalArgumentException malformed) { throw new SecurityException("Malformed original schedule delegation", malformed); }
            DelegationAuthority.Delegation original;
            try {
                original=authority.revalidate(originalId,graphs.bindings(version,expected.tenantId(),actor),workload,DelegationAuthority.Stage.DISPATCH);
            } catch (org.springframework.security.access.AccessDeniedException denied) {
                throw new SecurityException("Original automatic authority denied",denied);
            } catch (IllegalStateException state) {
                if(state instanceof com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected
                        || java.util.Set.of("Delegation expired","Delegation not found","Delegation original binding differs").contains(state.getMessage()))
                    throw new SecurityException("Original automatic evidence rejected",state);
                throw state;
            }
            if (original.evidence().purpose() != DelegationAuthority.Purpose.AUTO_SCHEDULE)
                throw new SecurityException("Interactive delegation cannot restore automatic scheduling");
    }

}
