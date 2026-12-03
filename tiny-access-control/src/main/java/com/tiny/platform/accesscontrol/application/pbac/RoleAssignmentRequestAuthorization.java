package com.tiny.platform.accesscontrol.application.pbac;

import java.util.function.Supplier;
import java.util.function.Function;

/** Typed proposal input is untrusted intent, not identity, grants or authoritative facts. */
public interface RoleAssignmentRequestAuthorization extends PbacOperationExecutor {
    record Proposal(long targetUserId, long roleId, String actionType, String activationReviewDigest, java.time.Instant requestedEndTime, Long targetAssignmentId, Long targetAssignmentRevision) {
        public Proposal(long targetUserId,long roleId,String actionType,String digest,java.time.Instant end){this(targetUserId,roleId,actionType,digest,end,null,null);}
        public Proposal(long targetUserId,long roleId,String actionType){this(targetUserId,roleId,actionType,null,null);}
        public Proposal(long targetUserId,long roleId,String actionType,String digest){this(targetUserId,roleId,actionType,digest,null);}
        public Proposal {
            if((targetAssignmentId==null)!=(targetAssignmentRevision==null) || (targetAssignmentId!=null && (!"REVOKE".equals(actionType) || targetAssignmentId<=0 || targetAssignmentRevision<=0)))throw new IllegalArgumentException("Exact assignment revocation requires positive identity and generation");
            if (requestedEndTime != null && (!"GRANT".equals(actionType) || requestedEndTime.getNano()!=0)) throw new IllegalArgumentException("Only GRANT accepts a second-precision expiry");
            if (targetUserId <= 0 || roleId <= 0 || !("GRANT".equals(actionType) || "REVOKE".equals(actionType))) {
                throw new IllegalArgumentException("Invalid role request proposal");
            }
        }
    }
    default <T> T execute(PbacExecutionService.Invocation invocation, String activationReviewDigest, Supplier<T> operation) {
        return execute(invocation,operation);
    }
    <T> T query(PbacExecutionService.Invocation invocation, Function<QueryAuthorization, T> operation);
    /** Presentation only; must be called within this executor's active authorized query callback. */
    java.util.Map<Long, java.util.Set<String>> projectActions(QueryAuthorization query, java.util.List<Long> requestIds);
    /** Read-only intent projection; never reserves permission or substitutes for final submission. */
    void precheck(Proposal proposal, Runnable validation);
    <T> T submit(Proposal proposal, Supplier<T> operation);
}
