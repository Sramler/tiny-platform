package com.tiny.platform.infrastructure.scheduling.delegation;

import java.time.*;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Durable monotonic lease. Row tombstones are retained so retries cannot reuse an old epoch. */
public final class JdbcSchedulingExecutionLeaseStore implements SchedulingExecutionLeaseStore {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    public JdbcSchedulingExecutionLeaseStore(DataSource source, Clock clock) {
        this.jdbc = new JdbcTemplate(source); this.clock = clock;
        this.jdbc.setQueryTimeout(5);
    }
    private void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Execution lease requires a business transaction");
    }
    private Instant deadline(Duration lifetime) {
        if (lifetime == null || lifetime.isNegative() || lifetime.isZero() || lifetime.compareTo(Duration.ofSeconds(30)) > 0)
            throw new IllegalArgumentException("Lease lifetime must be positive and at most 30 seconds");
        return clock.instant().plus(lifetime).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    }
    private static long micros(Instant value){return Math.addExact(Math.multiplyExact(value.getEpochSecond(),1_000_000L),value.getNano()/1000);}
    private static Instant instant(long micros){return Instant.ofEpochSecond(Math.floorDiv(micros,1_000_000L),Math.floorMod(micros,1_000_000L)*1000);}
    private SchedulingExecutionLease lock(long id) {
        return jdbc.query("SELECT instance_id,delegation_id,workload_principal,worker_id,epoch,valid_until_micros,input_hash FROM scheduling_execution_lease WHERE instance_id=? FOR UPDATE",
            (rs,n) -> new SchedulingExecutionLease(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3),
                rs.getString(4), rs.getLong(5), instant(rs.getLong(6)), rs.getString(7)), id).stream().findFirst().orElse(null);
    }
    @Override public SchedulingExecutionLease claim(long id, UUID delegation, String principal, String worker, String hash, Duration lifetime) {
        transaction(); Instant until=deadline(lifetime);
        new SchedulingExecutionLease(id,delegation,principal,worker,1,until,hash);
        jdbc.update("INSERT IGNORE INTO scheduling_execution_lease(instance_id,delegation_id,workload_principal,worker_id,epoch,valid_until_micros,input_hash) VALUES(?,?,?,?,1,?,?)",
            id,delegation.toString(),principal,worker,0L,hash);
        var current=lock(id);
        if (!current.delegationId().equals(delegation) || !current.inputHash().equals(hash))
            throw new SecurityException("Execution delegation or immutable input changed");
        if (clock.instant().isBefore(current.validUntil())) throw new SecurityException("Instance has a live execution lease");
        long next=Math.addExact(current.epoch(),1);
        jdbc.update("UPDATE scheduling_execution_lease SET workload_principal=?,worker_id=?,epoch=?,valid_until_micros=? WHERE instance_id=?",
            principal,worker,next,micros(until),id);
        return new SchedulingExecutionLease(id,delegation,principal,worker,next,until,hash);
    }
    @Override public void requireCurrent(SchedulingExecutionLease expected) {
        transaction(); expected.requireCurrent(lock(expected.instanceId()),clock.instant());
    }
    @Override public SchedulingExecutionLease renew(SchedulingExecutionLease expected, Duration lifetime) {
        requireCurrent(expected); Instant until=deadline(lifetime);
        jdbc.update("UPDATE scheduling_execution_lease SET valid_until_micros=? WHERE instance_id=?",micros(until),expected.instanceId());
        return new SchedulingExecutionLease(expected.instanceId(),expected.delegationId(),expected.workloadPrincipal(),expected.workerId(),expected.epoch(),until,expected.inputHash());
    }
    @Override public void release(SchedulingExecutionLease expected) {
        requireCurrent(expected);
        jdbc.update("UPDATE scheduling_execution_lease SET valid_until_micros=? WHERE instance_id=?",0L,expected.instanceId());
    }
}
