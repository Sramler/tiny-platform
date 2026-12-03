import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.*;
import java.util.*;

/** No database or fabricated authentication. Exercises the exact initialization source conditions. */
public class PlatformRoleApprovalInitializationTest {
    static final Instant NOW=Instant.parse("2026-10-13T00:00:00Z");
    static final PlatformRoleApprovalInitialization.Plan PLAN=new PlatformRoleApprovalInitialization.Plan(
        "00000000-0000-0000-0000-000000000001","test","test","server",3,6,0,"","","","",NOW);
    static Map<Attribute,Value> facts(){return new HashMap<>(Map.of(
        (new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("3"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),new Text("1"),
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")),new Text("4"),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text("40"),
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"assignmentAction")),new Text("GRANT"),(new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT"),
        (new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetEnabled")),new Flag(true),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleEnabled")),new Flag(true)));}
    static Outcome decide(Map<Attribute,Value> facts,boolean source,Scope scope){
        var e=PlatformRoleApprovalInitialization.entries(OfflineOperationConfigurationFixtureTest.load(),PLAN).stream().filter(x->x.action().equals("platform:role:delegation:grant")).findFirst().orElseThrow();
        var p=new Policy("test",PlatformRoleApprovalInitialization.SCOPE,e.action(),e.resource(),Effect.ALLOW,new Constant(true),Set.of());
        var g=new Grant("g","a","3",PlatformRoleApprovalInitialization.SCOPE,e.action(),e.resource(),e.condition(),NOW.minusSeconds(1),NOW.plusSeconds(60));
        var request=new Request("3",scope,scope,e.action(),e.resource(),true,facts,NOW);
        return new PolicyDecisionPoint().evaluate(request,source?List.of(g):List.of(),List.of(p),List.of(),Set.of()).outcome();
    }
    static void check(boolean v,String name){if(!v)throw new AssertionError(name);}
    public static void main(String[] args){
        PlatformRoleApprovalInitialization.validateShape(PLAN);
        check(decide(facts(),true,PlatformRoleApprovalInitialization.SCOPE)==Outcome.ALLOW,"first exact pair");
        var f=facts();f.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")),new Text("5"));f.put((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"roleId")),new Text("50"));check(decide(f,true,PlatformRoleApprovalInitialization.SCOPE)==Outcome.ALLOW,"second exact pair");
        for(var replacement:List.of(Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),new Text("1")),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"requestedBy")),new Text("3")),Map.entry((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetUserId")),new Text("3")))){
            f=facts();f.put(replacement.getKey(),replacement.getValue());check(decide(f,true,PlatformRoleApprovalInitialization.SCOPE)!=Outcome.ALLOW,"rejected "+replacement.getKey());
        }
        f=facts();f.put((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("STALE"));check(decide(f,true,PlatformRoleApprovalInitialization.SCOPE)==Outcome.ALLOW,"recency belongs to resource security configuration");
        f=facts();f.remove((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")));check(decide(f,true,PlatformRoleApprovalInitialization.SCOPE)==Outcome.ALLOW,"no implicit factor requirement in authorization predicate");
        check(decide(facts(),false,PlatformRoleApprovalInitialization.SCOPE)!=Outcome.ALLOW,"revoked source");
        check(decide(facts(),true,new Scope(ScopeKind.TENANT,"1"))!=Outcome.ALLOW,"tenant scope");
        check(PlatformRoleApprovalInitialization.entries(OfflineOperationConfigurationFixtureTest.load(),PLAN).stream().noneMatch(e->e.action().endsWith(":submit")||e.action().equals("platform:user:create")),"no proposal or user admin grant");
        System.out.println("PASS: general reviewer condition checks; arbitrary future targets, independent subject, resource-configured verification boundary, revoked source and scope boundary");
    }
}
