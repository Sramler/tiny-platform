package com.tiny.platform.infrastructure.scheduling.delegation;

import org.springframework.security.access.AccessDeniedException;

/** A trusted scheduling check rejected automatic continuation; this never authorizes result disposal. */
public final class SchedulingAuthorizationFailure extends AccessDeniedException {
    public enum Reason {
        EXECUTION_TASK_UNAVAILABLE, EXECUTION_RUN_CANCELLED, EXECUTION_GRAPH_UNAVAILABLE,
        EXECUTION_INPUT_UNAVAILABLE, EXECUTION_OBJECT_UNAVAILABLE, CHILD_EXECUTION_AUTHORITY_REJECTED,
        ORIGINAL_EXECUTION_IDENTITY_UNAVAILABLE, ORIGINAL_AUTHORIZATION_REJECTED,
        ORIGINAL_DELEGATION_NOT_FOUND, ORIGINAL_DELEGATION_BINDING_CHANGED,
        ORIGINAL_POLICY_REJECTED, ORIGINAL_VERIFICATION_REQUIRED
    }
    private final Reason reason;
    private final com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference lease;
    public SchedulingAuthorizationFailure(Reason reason, String message) {
        super(message); this.reason=java.util.Objects.requireNonNull(reason); this.lease=null;
    }
    public SchedulingAuthorizationFailure(Reason reason, RuntimeException cause) {
        this(reason,cause,null);
    }
    private SchedulingAuthorizationFailure(Reason reason, RuntimeException cause,
            com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference lease) {
        super(reason.name(),cause); this.reason=java.util.Objects.requireNonNull(reason); this.lease=lease;
    }
    public Reason reason() { return reason; }
    public com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference lease() { return lease; }
    SchedulingAuthorizationFailure atLease(com.tiny.platform.infrastructure.scheduling.model.SchedulingExecutionLeaseReference original) {
        return new SchedulingAuthorizationFailure(reason,this,original);
    }

    /** A database/transaction failure wrapped by a guard is not evidence of a policy denial. */
    static boolean infrastructureFailure(Throwable failure) {
        var seen=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable,Boolean>());
        for(Throwable current=failure;current!=null&&seen.add(current);current=current.getCause()) {
            if(current instanceof org.springframework.dao.DataAccessException
                    || current instanceof org.springframework.transaction.TransactionException
                    || current instanceof java.sql.SQLException) return true;
        }
        return false;
    }
}
