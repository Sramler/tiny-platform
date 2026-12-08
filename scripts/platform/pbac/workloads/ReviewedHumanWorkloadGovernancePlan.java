import java.time.*;
import java.util.*;
import com.tiny.platform.accesscontrol.application.pbac.WorkloadSourceGovernance;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Pure review boundary. This class does not create roles, activate sources or execute SQL. */
public final class ReviewedHumanWorkloadGovernancePlan {
    private ReviewedHumanWorkloadGovernancePlan() {}
    public record Actor(long userId, String snapshotSha256) {}
    public record Navigation(String catalogRevision, Set<String> selectedKeys) { public Navigation { selectedKeys=Set.copyOf(selectedKeys); } }
    public record Capability(String executionPoint, String action, String resourceType) {}
    public record Plan(UUID commandId, String ticket, ReviewedWorkloadRegistration.TargetBinding target,
                       String runtimeSha256, String registryVersion, Actor proposer, Actor reviewer,
                       String workload, Scope governedScope, Instant startsAt, Instant endsAt,
                       List<Capability> proposerCapabilities, List<Capability> reviewerCapabilities,
                       GrantAuthorityLimits grantLimits, Navigation proposerNavigation, Navigation reviewerNavigation) {
        public Plan {
            proposerCapabilities = List.copyOf(proposerCapabilities);
            reviewerCapabilities = List.copyOf(reviewerCapabilities);
        }
    }
    /** Approved maximum is an explicit caller input, never an implicit renewal/default. */
    public static void validate(Plan p, OperationRegistry registry, Instant now, Duration approvedMaximum) {
        Objects.requireNonNull(p); Objects.requireNonNull(registry); Objects.requireNonNull(now);
        require(p.commandId()!=null && text(p.ticket()) && text(p.workload()), "Explicit command, ticket and workload required");
        require(p.proposer()!=null && p.reviewer()!=null && p.proposer().userId()>0 && p.reviewer().userId()>0
                && p.proposer().userId()!=p.reviewer().userId(), "Two distinct explicit platform subjects required");
        require(sha(p.proposer().snapshotSha256()) && sha(p.reviewer().snapshotSha256()) && sha(p.runtimeSha256()), "Reviewed actor/runtime digests required");
        var b=Objects.requireNonNull(p.target());
        require(text(b.database()) && text(b.namespace()) && text(b.deploymentUid()) && text(b.serverUuid()) && text(b.operatorIdentity())
                && sha(b.writerFreezeSha256()) && b.headEpoch()>=0
                && (b.headEpoch()==0 ? "ABSENT".equals(b.headDigest()) : sha(b.headDigest())), "Complete target and stopped-writer binding required");
        require("standard_cluster".equals(b.environment()) || ("owned-mysql".equals(b.environment()) && b.database().matches("tp_pbac_[a-f0-9]{32}"))
                || ("local-dev".equals(b.environment()) && b.namespace().matches("local-dev:[1-9][0-9]*") && sha(b.deploymentUid())
                    && b.operatorIdentity().startsWith(b.namespace().substring("local-dev:".length())+":") && b.operatorIdentity().matches("[1-9][0-9]*:[^@\\s]+@[a-fA-F0-9-]{36}")), "Unsupported target environment");
        require(text(p.registryVersion()) && !"UNVERSIONED".equals(p.registryVersion()) && p.registryVersion().equals(registry.configurationVersion()), "Registry snapshot drift");
        require(approvedMaximum!=null && !approvedMaximum.isNegative() && !approvedMaximum.isZero()
                && p.startsAt()!=null && p.endsAt()!=null && p.startsAt().getNano()==0 && p.endsAt().getNano()==0 && now.isBefore(p.endsAt()) && p.endsAt().isAfter(p.startsAt())
                && Duration.between(p.startsAt(),p.endsAt()).compareTo(approvedMaximum)<=0, "Explicit unexpired finite approved window required");
        capabilities(p.proposerCapabilities(), Set.of(WorkloadSourceGovernance.READ, WorkloadSourceGovernance.PROPOSE, WorkloadSourceGovernance.REVOKE), registry);
        capabilities(p.reviewerCapabilities(), Set.of(WorkloadSourceGovernance.READ, WorkloadSourceGovernance.APPROVE), registry);
        require(p.governedScope()!=null && (p.governedScope().kind()==ScopeKind.PLATFORM || p.governedScope().kind()==ScopeKind.TENANT && p.governedScope().id().matches("[1-9][0-9]*")), "Explicit governed PLATFORM or canonical TENANT scope required");
        for(var selection:List.of(p.proposerNavigation(),p.reviewerNavigation())) { require(sha(selection.catalogRevision()) && !selection.selectedKeys().isEmpty(),"Explicit reviewed navigation required"); selection.selectedKeys().forEach(com.tiny.platform.accesscontrol.domain.navigation.RoleNavigationCatalog::validateKey); }
        var limits=Objects.requireNonNull(p.grantLimits());
        require(limits.mode()==GrantAuthorityLimits.Mode.BOUNDED && !limits.limits().isEmpty(), "Explicit nonempty bounded grant ceilings required");
        for(var entry:limits.limits()) {
            var op=registry.requireAction(entry.action());
            require(op.resourceType().equals(entry.resourceType()) && Collections.disjoint(op.executionPoints(), WorkloadSourceGovernance.POINTS), "Exact business target required; governance cannot delegate itself");
            op.attributeSchema().validate(entry.condition());
            require(positiveObjectRestriction(entry.condition()) || platformExportUsageRows(p, entry),
                    "Ceiling needs an explicit positive resource restriction");
            if(op.fieldCapabilities()!=null) {require(entry.fieldRules()!=null,"Explicit field ceiling required");op.fieldCapabilities().validate(entry.fieldRules());}
            else require(entry.fieldRules()==null,"Unsupported field ceiling");
        }
    }
    private static void capabilities(List<Capability> entries,Set<String> expected,OperationRegistry registry) {
        require(entries.size()==expected.size() && entries.stream().map(Capability::executionPoint).collect(java.util.stream.Collectors.toSet()).equals(expected),"Exact separated governance capabilities required");
        for(var entry:entries) {
            var op=registry.requireExecutionPoint(entry.executionPoint());
            require(op.action().equals(entry.action()) && op.resourceType().equals(entry.resourceType()) && WorkloadSourceGovernance.RESOURCE.equals(entry.resourceType())
                    && op.executionPoints().size()==1,"Registry governance mapping mismatch or combined execution points");
        }
    }
    static boolean platformExportUsageRows(Plan plan, GrantAuthorityLimits.Entry entry) {
        return "local-dev".equals(plan.target().environment())
                && "export-worker".equals(plan.workload())
                && new Scope(ScopeKind.PLATFORM, "platform").equals(plan.governedScope())
                && "platform:export:usage-row".equals(entry.action())
                && "native-export-usage".equals(entry.resourceType())
                && new Equal(new Attribute(Namespace.RESOURCE, "tenantId"), new Text("platform")).equals(entry.condition());
    }

    // Conservative syntax boundary, not a replacement for final runtime containment/object checks.
    private static boolean positiveObjectRestriction(Condition c) {
        if(c instanceof Equal e) return e.attribute().namespace()==Namespace.RESOURCE
                && !Set.of("scopeType","scopeId","tenantId").contains(e.attribute().name()) && e.expected() instanceof Text t && !t.value().isBlank();
        if(c instanceof All a) return a.conditions().stream().anyMatch(ReviewedHumanWorkloadGovernancePlan::positiveObjectRestriction);
        if(c instanceof Any a) return !a.conditions().isEmpty() && a.conditions().stream().allMatch(ReviewedHumanWorkloadGovernancePlan::positiveObjectRestriction);
        return false;
    }
    private static boolean text(String value){return value!=null&&!value.isBlank();}
    private static boolean sha(String value){return value!=null&&value.matches("[a-f0-9]{64}");}
    private static void require(boolean condition,String message){if(!condition)throw new IllegalArgumentException(message);}
}
