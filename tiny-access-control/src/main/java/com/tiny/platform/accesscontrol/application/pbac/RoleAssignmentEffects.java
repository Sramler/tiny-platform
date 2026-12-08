package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.util.*;

/** Prospective role assignment information, never a replacement for the final object decision. */
public final class RoleAssignmentEffects {
    private RoleAssignmentEffects() {}
    public enum Status { AVAILABLE, CONDITIONAL, UNACTIVATED, UNREGISTERED, INVALID_SOURCE, SUBJECT_EXCLUDED, DENIED }
    public record Entry(long targetUserId,long roleId,long sourceId,String action,String resourceType,Status status) {}
    public record WorkflowCandidate(long roleId, String processKey, String definitionId) {
        public WorkflowCandidate {
            if (roleId <= 0 || processKey == null || processKey.isBlank() || definitionId == null || definitionId.isBlank()) {
                throw new IllegalArgumentException("Verified workflow role use required");
            }
        }
    }

    /** A domain contribution identifies roles configured on its verified deployed model. */
    public interface WorkflowCandidateRoles {
        Optional<WorkflowCandidate> platformRole(long roleId);
    }

    public record Report(String digest,long targetUserId,Scope scope,List<Long> roleIds,long policyEpoch,List<Entry> entries,boolean canConfirm,java.time.Instant requestedEndTime,List<WorkflowCandidate> workflowCandidates) {
        public Report(String digest,long targetUserId,Scope scope,List<Long> roleIds,long policyEpoch,List<Entry> entries,boolean canConfirm){this(digest,targetUserId,scope,roleIds,policyEpoch,entries,canConfirm,null);}
        public Report(String digest,long targetUserId,Scope scope,List<Long> roleIds,long policyEpoch,List<Entry> entries,
                      boolean canConfirm,java.time.Instant requestedEndTime) {
            this(digest,targetUserId,scope,roleIds,policyEpoch,entries,canConfirm,requestedEndTime,List.of());
        }
        public Report {
            roleIds=List.copyOf(roleIds);entries=List.copyOf(entries);workflowCandidates=List.copyOf(workflowCandidates);
        }
    }
    public static final class ReviewRequired extends RuntimeException {
        private final Report report;
        public ReviewRequired(Report report) { super("Role assignment requires an effective-capability review");this.report=report; }
        public Report report(){return report;}
        public boolean canConfirm(){return report.canConfirm();}
    }
    public static void requireConfirmed(Report report,String digest) {
        boolean possible=!report.workflowCandidates().isEmpty() || report.entries().stream().anyMatch(e->e.status()==Status.AVAILABLE || e.status()==Status.CONDITIONAL);
        if(!possible || !report.canConfirm())throw new ReviewRequired(report);
        Set<String> confirmations=Set.of();
        if(digest!=null) {
            String[] values=digest.split(",",-1);
            if(values.length>50 || Arrays.stream(values).anyMatch(v->!v.matches("[a-f0-9]{64}")))throw new ReviewRequired(report);
            confirmations=new HashSet<>(Arrays.asList(values));
        }
        boolean review=!report.workflowCandidates().isEmpty() || report.entries().stream().anyMatch(e->e.status()!=Status.AVAILABLE);
        if((review || digest!=null) && !confirmations.contains(report.digest()))throw new ReviewRequired(report);
    }
    public static Status classify(long subject,Condition source,SourceAuthorization authorization,List<Policy> policies,List<PlatformConstraint> constraints) {
        if(authorization==null)return Status.UNACTIVATED;
        Map<Attribute,Value> facts=Map.of(new Attribute(Namespace.SUBJECT,"id"),new Text(Long.toString(subject)));
        boolean unknown=false;
        for(var constraint:constraints)if(constraint.action().equals(authorization.action()) && constraint.resourceType().equals(authorization.resourceType())) {
            Match match=constraint.condition().evaluate(facts);if(match==Match.TRUE)return Status.DENIED;if(match==Match.UNKNOWN)unknown=true;
        }
        for(var policy:policies)if(policy.effect()==Effect.DENY && policy.scope().equals(authorization.scope()) && policy.action().equals(authorization.action()) && policy.resourceType().equals(authorization.resourceType())) {
            Match match=policy.condition().evaluate(facts);if(match==Match.TRUE)return Status.DENIED;if(match==Match.UNKNOWN)unknown=true;
        }
        Match match=source.evaluate(facts);if(match==Match.FALSE)return Status.SUBJECT_EXCLUDED;if(match==Match.UNKNOWN)unknown=true;
        if(!authorization.allowPolicies().isEmpty()) {
            boolean positive=false,uncertain=false;
            for(var restriction:authorization.allowPolicies()) {
                Match result=restriction.condition().evaluate(facts);
                if(result==Match.TRUE){positive=true;if(!restriction.obligations().isEmpty())unknown=true;}
                if(result==Match.UNKNOWN)uncertain=true;
            }
            if(!positive && !uncertain)return Status.SUBJECT_EXCLUDED;
            if(uncertain)unknown=true;
        }
        return unknown?Status.CONDITIONAL:Status.AVAILABLE;
    }
}
