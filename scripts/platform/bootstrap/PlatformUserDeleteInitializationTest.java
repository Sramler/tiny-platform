import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.*;
import java.util.*;

/** Pure target, role-derived source and generic-policy checks; no database access. */
public final class PlatformUserDeleteInitializationTest {
    public static void main(String[] args)throws Exception {
        PlatformUserDeleteInitialization.approvedTargets(1481,1040,21913,5804);
        rejects(()->PlatformUserDeleteInitialization.approvedTargets(3287,1040,21913,5804));
        rejects(()->PlatformUserDeleteInitialization.approvedTargets(1481,1050,21913,5804));
        rejects(()->PlatformUserDeleteInitialization.approvedTargets(1481,1040,21913,5803));
        var source=PlatformUserDeleteInitialization.condition(1481);
        require(source.equals(new Constant(true)));require(source.evaluate(Map.of())==Match.TRUE);
        require(source.evaluate(Map.of(new Attribute(Namespace.SUBJECT,"id"),new Text("3287")))==Match.TRUE);
        var policy=new Policy("platform-user-eligibility-delete",new Scope(ScopeKind.PLATFORM,"platform"),"platform:user:delete","platform-user",Effect.ALLOW,new Equal((new PolicyModel.Attribute(PolicyModel.Namespace.ENVIRONMENT,"totpRecency")),new Text("RECENT")),Set.of());
        var release=new PolicyRelease(10,List.of(policy),List.of());PlatformUserDeleteInitialization.validatePolicy(release);
        rejects(()->PlatformUserDeleteInitialization.validatePolicy(new PolicyRelease(9,List.of(policy),List.of())));
        var restricted=new Policy(policy.id(),policy.scope(),policy.action(),policy.resourceType(),policy.effect(),new All(List.of(source,PolicyGovernanceRecovery.condition(1481))),Set.of());
        rejects(()->PlatformUserDeleteInitialization.validatePolicy(new PolicyRelease(10,List.of(restricted),List.of())));
        rejects(()->PlatformUserDeleteInitialization.validatePolicy(new PolicyRelease(10,List.of(policy,policy),List.of())));
        String hash="a".repeat(64);Instant now=Instant.parse("2026-10-20T00:00:00Z");
        var plan=new PlatformUserDeleteInitialization.Plan("00000000-0000-0000-0000-000000000001","operator","ticket","tiny_web","server",1481,1040,21913,5804,10,hash,hash,hash,hash,4,5,hash,"Asia/Shanghai",now.plusSeconds(1800));
        PlatformUserDeleteInitialization.validatePlan(plan,now);
        rejects(()->PlatformUserDeleteInitialization.validatePlan(plan,now.plusSeconds(1800)));
        System.out.println("PASS: explicit installation targets, role-based Constant(true), generic RECENT policy, no subject whitelist and bounded plan");
    }
    interface Checked {void run()throws Exception;}
    static void rejects(Checked action)throws Exception{try{action.run();throw new AssertionError("Expected refusal");}catch(IllegalArgumentException|IllegalStateException expected){}}
    static void require(boolean value){if(!value)throw new AssertionError("Delete installation boundary changed");}
}
