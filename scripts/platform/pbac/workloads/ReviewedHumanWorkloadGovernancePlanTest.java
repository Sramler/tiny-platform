import java.time.*;
import java.util.*;
import com.tiny.platform.accesscontrol.application.pbac.WorkloadSourceGovernance;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

/** Offline executable contract tests; no database, accounts or authorization mutations. */
public final class ReviewedHumanWorkloadGovernancePlanTest {
    private static final Instant NOW=Instant.parse("2026-01-01T00:00:00Z");
    private static final String SHA="a".repeat(64);
    private static int checks;
    public static void main(String[] args) {
        var definitions=new ArrayList<OperationRegistry.Operation>();
        for(String point:WorkloadSourceGovernance.POINTS) definitions.add(new OperationRegistry.Operation("test:workload:"+point.substring(point.indexOf('.')+1),"workload-source",Set.of(point),WorkloadSourceGovernance.SCHEMA));
        var field=new Attribute(Namespace.RESOURCE,"product");
        definitions.add(new OperationRegistry.Operation("test:record:edit","record",Set.of("record.edit"),new AttributeSchema(Map.of(field,AttributeSchema.Type.TEXT))));
        definitions.add(new OperationRegistry.Operation("test:record:fields","record",Set.of("record.fields"),new AttributeSchema(Map.of(field,AttributeSchema.Type.TEXT)),new FieldAccess.Capabilities(Set.of("title"),Set.of("title"))));
        var registry=new OperationRegistry(definitions,"test-registry-17");
        var limits=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("test:record:edit","record",new Equal(field,new Text("explicit-product")))));
        var plan=plan(registry,22,limits,NOW.plusSeconds(1800),registry.configurationVersion());
        ReviewedHumanWorkloadGovernancePlan.validate(plan,registry,NOW,Duration.ofMinutes(30)); checks++;
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,11,limits,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,limits,NOW.plusSeconds(1801),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,limits,NOW.plusSeconds(1799).plusNanos(1),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        ReviewedHumanWorkloadGovernancePlan.validate(plan,registry,NOW.plusSeconds(1),Duration.ofMinutes(30)); checks++;
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan,registry,NOW.plusSeconds(1800),Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,limits,NOW.plusSeconds(1800),"stale"),registry,NOW,Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,GrantAuthorityLimits.unrestricted(),NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of()),NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(withScope(plan,null),registry,NOW,Duration.ofMinutes(30)));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(withScope(plan,new Scope(ScopeKind.TENANT,"01")),registry,NOW,Duration.ofMinutes(30)));
        var wrong=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("test:record:edit","other",new Equal(field,new Text("explicit-product")))));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,wrong,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        var unknown=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("test:record:missing","record",new Equal(field,new Text("explicit-product")))));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,unknown,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        for(Condition unsafe:List.of(new Constant(true),new Same(field,field),new Any(List.of(new Equal(field,new Text("explicit-product")),new Constant(true))))) {
            var unsafeLimits=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("test:record:edit","record",unsafe)));
            reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,unsafeLimits,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        }
        var enumerated = new Any(List.of(new Equal(field,new Text("first")),new Equal(field,new Text("second"))));
        var enumeratedLimits = new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,
                List.of(new GrantAuthorityLimits.Entry("test:record:edit","record",enumerated)));
        ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,enumeratedLimits,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30));
        checks++;
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(withCapabilities(plan,plan.reviewerCapabilities(),plan.proposerCapabilities()),registry,NOW,Duration.ofMinutes(30)));
        var duplicate=new ArrayList<>(plan.proposerCapabilities()); duplicate.set(2,duplicate.getFirst());
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(withCapabilities(plan,duplicate,plan.reviewerCapabilities()),registry,NOW,Duration.ofMinutes(30)));
        var approval=registry.requireExecutionPoint(WorkloadSourceGovernance.APPROVE);
        var selfDelegation=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry(approval.action(),approval.resourceType(),new Equal(new Attribute(Namespace.RESOURCE,"principalId"),new Text("explicit-workload")))));
        reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,selfDelegation,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        for(var rules:Arrays.asList(null,new FieldAccess.Rules(Set.of("title"),Set.of("secret")))) {
            var fields=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("test:record:fields","record",new Equal(field,new Text("explicit-product")),rules)));
            reject(()->ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,fields,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)));
        }
        var fields=new GrantAuthorityLimits(GrantAuthorityLimits.Mode.BOUNDED,List.of(new GrantAuthorityLimits.Entry("test:record:fields","record",new Equal(field,new Text("explicit-product")),new FieldAccess.Rules(Set.of("title"),Set.of("title")))));
        ReviewedHumanWorkloadGovernancePlan.validate(plan(registry,22,fields,NOW.plusSeconds(1800),registry.configurationVersion()),registry,NOW,Duration.ofMinutes(30)); checks++;
        var localTarget = new ReviewedWorkloadRegistration.TargetBinding("local-dev","tiny_web","local-dev:501",
                SHA,"local-server",17,SHA,SHA,"501:operator@12345678-1234-1234-1234-123456789abc");
        var export = new ReviewedHumanWorkloadGovernancePlan.Plan(plan.commandId(),plan.ticket(),localTarget,
                plan.runtimeSha256(),plan.registryVersion(),plan.proposer(),plan.reviewer(),"export-worker",
                plan.governedScope(),plan.startsAt(),plan.endsAt(),plan.proposerCapabilities(),plan.reviewerCapabilities(),
                plan.grantLimits(),plan.proposerNavigation(),plan.reviewerNavigation());
        var platform = new Equal(new Attribute(Namespace.RESOURCE,"tenantId"),new Text("platform"));
        var exportRows = new GrantAuthorityLimits.Entry("platform:export:usage-row","native-export-usage",platform);
        if (!ReviewedHumanWorkloadGovernancePlan.platformExportUsageRows(export,exportRows)
                || ReviewedHumanWorkloadGovernancePlan.platformExportUsageRows(plan,exportRows)
                || ReviewedHumanWorkloadGovernancePlan.platformExportUsageRows(export,new GrantAuthorityLimits.Entry(
                        "platform:export:usage-row","native-export-usage",new Constant(true)))
                || ReviewedHumanWorkloadGovernancePlan.platformExportUsageRows(export,new GrantAuthorityLimits.Entry(
                        "platform:export:user-row","native-export-user",platform))) {
            throw new AssertionError("Unexpected platform export row ceiling");
        }
        checks+=4;
        System.out.println("HUMAN_WORKLOAD_PLAN_CONTRACT_PASS checks="+checks+" NO_PROVISION_NO_DATABASE");
    }
    private static ReviewedHumanWorkloadGovernancePlan.Plan plan(OperationRegistry registry,long reviewer,GrantAuthorityLimits limits,Instant end,String version) {
        var target=new ReviewedWorkloadRegistration.TargetBinding("standard_cluster","explicit_db","explicit_namespace","explicit_deployment","explicit_server",17,SHA,SHA,"explicit_operator");
        return new ReviewedHumanWorkloadGovernancePlan.Plan(UUID.randomUUID(),"review-ticket",target,SHA,version,
                new ReviewedHumanWorkloadGovernancePlan.Actor(11,SHA),new ReviewedHumanWorkloadGovernancePlan.Actor(reviewer,SHA),"explicit-workload",new Scope(ScopeKind.PLATFORM,"platform"),NOW,end,
                capabilities(registry,WorkloadSourceGovernance.READ,WorkloadSourceGovernance.PROPOSE,WorkloadSourceGovernance.REVOKE),
                capabilities(registry,WorkloadSourceGovernance.READ,WorkloadSourceGovernance.APPROVE),limits,new ReviewedHumanWorkloadGovernancePlan.Navigation(SHA,Set.of("MENU:1")),new ReviewedHumanWorkloadGovernancePlan.Navigation(SHA,Set.of("MENU:1")));
    }
    private static ReviewedHumanWorkloadGovernancePlan.Plan withScope(ReviewedHumanWorkloadGovernancePlan.Plan p,Scope scope) {
        return new ReviewedHumanWorkloadGovernancePlan.Plan(p.commandId(),p.ticket(),p.target(),p.runtimeSha256(),p.registryVersion(),p.proposer(),p.reviewer(),p.workload(),scope,p.startsAt(),p.endsAt(),p.proposerCapabilities(),p.reviewerCapabilities(),p.grantLimits(),p.proposerNavigation(),p.reviewerNavigation());
    }
    private static ReviewedHumanWorkloadGovernancePlan.Plan withCapabilities(ReviewedHumanWorkloadGovernancePlan.Plan p,List<ReviewedHumanWorkloadGovernancePlan.Capability> proposer,List<ReviewedHumanWorkloadGovernancePlan.Capability> reviewer) {
        return new ReviewedHumanWorkloadGovernancePlan.Plan(p.commandId(),p.ticket(),p.target(),p.runtimeSha256(),p.registryVersion(),p.proposer(),p.reviewer(),p.workload(),p.governedScope(),p.startsAt(),p.endsAt(),proposer,reviewer,p.grantLimits(),p.proposerNavigation(),p.reviewerNavigation());
    }
    private static List<ReviewedHumanWorkloadGovernancePlan.Capability> capabilities(OperationRegistry r,String... points) {
        return Arrays.stream(points).map(point->{var op=r.requireExecutionPoint(point);return new ReviewedHumanWorkloadGovernancePlan.Capability(point,op.action(),op.resourceType());}).toList();
    }
    private static void reject(Runnable action){try{action.run();}catch(IllegalArgumentException expected){checks++;return;}throw new AssertionError("Invalid plan accepted");}
}
