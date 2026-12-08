package com.tiny.platform.accesscontrol.infrastructure.jpa.pbac;

import com.tiny.platform.accesscontrol.application.pbac.OperationVerification;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Scope;
import java.sql.Connection;
import java.util.*;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** A single scope/action row is shared by every API and presentation of that operation. */
public final class JdbcOperationVerificationStore {
    private record ConfigurationKey(long owner, String action) {}
    private record LockedReads(ConnectionHolder connection, Map<ConfigurationKey, OperationVerification.Requirement> values) {}
    private static final ThreadLocal<LockedReads> LOCKED_READS = new ThreadLocal<>();

    private final JdbcTemplate jdbc;
    public JdbcOperationVerificationStore(JdbcTemplate jdbc){this.jdbc=Objects.requireNonNull(jdbc);}

    public static <T> T reuseLockedNavigationReads(DataSource source, Supplier<T> projection) {
        return reuseLockedReads(source, projection);
    }

    /** Only the configuration row (or its locked gap) is reusable inside this RR transaction. */
    public static <T> T reuseLockedReads(DataSource source, Supplier<T> work) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),
                    Connection.TRANSACTION_REPEATABLE_READ)
                || !(TransactionSynchronizationManager.getResource(source) instanceof ConnectionHolder holder)) {
            return work.get();
        }
        var previous = LOCKED_READS.get();
        LOCKED_READS.set(new LockedReads(holder, new HashMap<>()));
        try {
            return work.get();
        } finally {
            if (previous == null) LOCKED_READS.remove();
            else LOCKED_READS.set(previous);
        }
    }

    public OperationVerification.Requirement read(Scope scope,String action){
        var key = new ConfigurationKey(owner(scope), action);
        var locked = currentLockedReads();
        return locked == null ? readCurrent(key) : locked.values().computeIfAbsent(key, this::readCurrent);
    }

    private LockedReads currentLockedReads() {
        var locked = LOCKED_READS.get();
        return locked != null && TransactionSynchronizationManager.isActualTransactionActive()
            && TransactionSynchronizationManager.getResource(jdbc.getDataSource()) == locked.connection() ? locked : null;
    }

    private OperationVerification.Requirement readCurrent(ConfigurationKey key) {
        var rows=jdbc.query("SELECT revision,verification_required,accepted_methods,max_age_seconds FROM operation_verification_policy WHERE scope_owner_id=? AND action=?"+(TransactionSynchronizationManager.isActualTransactionActive()?" FOR SHARE":""),
            (rs,n)->new OperationVerification.Requirement(key.action(),Long.toString(rs.getLong(1)),rs.getBoolean(2),methods(rs.getString(3)),rs.getInt(4)),key.owner(),key.action());
        return rows.isEmpty()?OperationVerification.Requirement.absent(key.action()):rows.getFirst();
    }
    public OperationVerification.Requirement change(Scope scope,OperationVerification.Requirement desired,long actor){
        if(!TransactionSynchronizationManager.isActualTransactionActive()||TransactionSynchronizationManager.isCurrentTransactionReadOnly())throw new IllegalStateException("Owned writable verification transaction required");
        var key = new ConfigurationKey(owner(scope), desired.action());
        var locked = currentLockedReads();
        if (locked != null) locked.values().remove(key);
        jdbc.update("INSERT INTO operation_verification_policy(scope_owner_id,action,revision,verification_required,accepted_methods,max_age_seconds,updated_by) VALUES(?,?,0,FALSE,'',0,?) ON DUPLICATE KEY UPDATE scope_owner_id=scope_owner_id",owner(scope),desired.action(),actor);
        if(jdbc.update("UPDATE operation_verification_policy SET revision=revision+1,verification_required=?,accepted_methods=?,max_age_seconds=?,updated_by=?,updated_at=CURRENT_TIMESTAMP(6) WHERE scope_owner_id=? AND action=? AND revision=?",
            desired.required(),desired.methods().stream().map(Enum::name).sorted().collect(java.util.stream.Collectors.joining(",")),desired.maxAgeSeconds(),actor,owner(scope),desired.action(),Long.parseLong(desired.revision()))!=1)
            throw new ConcurrentModificationException("Verification configuration changed; reload while retaining your draft");
        return readCurrent(key);
    }
    public static long owner(Scope scope){return scope.kind()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.ScopeKind.PLATFORM?0:Long.parseLong(scope.id());}
    private static Set<OperationVerification.Method> methods(String text){if(text.isEmpty())return Set.of();var result=EnumSet.noneOf(OperationVerification.Method.class);for(String item:text.split(","))if(!result.add(OperationVerification.Method.valueOf(item)))throw new IllegalStateException("Duplicate persisted verification method");return result;}
}
