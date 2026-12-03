package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.Instant;
import java.util.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Executable governance contract. Permissions and customer limits are resolved from persisted configuration. */
public final class WorkloadSourceGovernance {
    private WorkloadSourceGovernance() {}
    public static final String RESOURCE = "workload-source";
    public static final String READ = "workload-source.read";
    public static final String PROPOSE = "workload-source.propose";
    public static final String APPROVE = "workload-source.approve";
    public static final String REVOKE = "workload-source.revoke";
    public static final Set<String> POINTS = Set.of(READ, PROPOSE, APPROVE, REVOKE);
    public static final AttributeSchema SCHEMA = new AttributeSchema(Map.ofEntries(
        Map.entry(new Attribute(Namespace.SUBJECT,"id"), AttributeSchema.Type.TEXT),
        Map.entry(new Attribute(Namespace.RESOURCE,"id"), AttributeSchema.Type.TEXT),
        Map.entry(new Attribute(Namespace.RESOURCE,"principalId"), AttributeSchema.Type.TEXT),
        Map.entry(new Attribute(Namespace.RESOURCE,"generation"), AttributeSchema.Type.INTEGER),
        Map.entry(new Attribute(Namespace.RESOURCE,"targetAction"), AttributeSchema.Type.TEXT),
        Map.entry(new Attribute(Namespace.RESOURCE,"targetResourceType"), AttributeSchema.Type.TEXT),
        Map.entry(new Attribute(Namespace.RESOURCE,"targetScopeType"), AttributeSchema.Type.TEXT),
        Map.entry(new Attribute(Namespace.RESOURCE,"targetScopeId"), AttributeSchema.Type.TEXT)));
    public static final ExecutionContract.Registry OPERATIONS = new ExecutionContract.Registry(
        POINTS.stream().sorted().map(point -> new ExecutionContract(RESOURCE, Set.of(point), SCHEMA).withPrimaryChecks()).toList());
    public static String action(OperationRegistry registry, String point) {
        if(!POINTS.contains(point)) throw new IllegalArgumentException("Unknown workload governance execution point");
        return registry.requireExecutionPoint(point).action();
    }
    /** Approval never permits a replacement actor or a changed head/policy version. */
    public static void requireApproval(String proposer,String approver,long proposedHead,long currentHead,
                                       long proposedEpoch,long currentEpoch,Instant deadline,Instant now) {
        if(proposer==null||approver==null||proposer.equals(approver)) throw new SecurityException("Independent workload source approval required");
        if(proposedHead!=currentHead||proposedEpoch!=currentEpoch||deadline==null||now==null||!now.isBefore(deadline))
            throw new SecurityException("Workload source proposal is stale");
    }
    /** Ceiling belongs to the same currently allowed governance source, never to business-use authority. */
    public static void requireCeiling(Decision decision,Grant governingSource,GrantAuthorityLimits ceiling,
                                      String governanceAction,String targetAction,String targetType,
                                      Condition condition,Map<Attribute,Value> facts,boolean grantingAuthority) {
        if(decision.outcome()!=Outcome.ALLOW||!decision.grantIds().equals(Set.of(governingSource.id()))
            ||!governanceAction.equals(governingSource.action())||!RESOURCE.equals(governingSource.resourceType())
            ||governingSource.authorization()==null||ceiling==null
            ||!ceiling.covers(targetAction,targetType,condition,facts,grantingAuthority))
            throw new SecurityException("Workload source grant exceeds the approving source authority");
    }
}
