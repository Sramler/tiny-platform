import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.*;
import java.util.*;

/** Pure exact 8->9 actor handoff and 9->10 business candidate checks. No database access. */
public final class PolicyGovernanceManagedActorsTest {
    public static void main(String[] args)throws Exception {
        String hash="a".repeat(64);Instant start=Instant.parse("2026-10-20T00:00:00Z"),end=start.plusSeconds(1800);
        var plan=new PolicyGovernanceManagedActors.Plan("00000000-0000-0000-0000-000000000001","operator","explicit-new-actors-ticket","server","tiny_web",1481,3289,8,hash,hash,hash,"/private/handoff.json","/private/candidate.json","00000000-0000-0000-0000-000000000002",hash,hash,hash,hash,"Asia/Shanghai",start,end);
        PolicyGovernanceManagedActors.validatePlan(plan,start,true);var shared=PolicyGovernanceManagedActors.shared(plan);
        require(shared.proposer()==1481&&shared.reviewer()==3289&&shared.baseEpoch()==9);
        require(shared.candidateDigest().equals(plan.candidateDigest()));require(shared.originalReceiptDigest().equals(plan.originalReceiptDigest()));
        require(PolicyGovernanceManagedActors.KEY.equals("PLATFORM_USER_DELETE_9_10_MANAGED_ACTORS"));
        PolicyGovernanceManagedActors.validatePlan(plan,end.plusSeconds(1),false);
        rejects(()->PolicyGovernanceManagedActors.validatePlan(plan,end,true));
        require(PolicyGovernanceManagedActors.storedCivil(start).equals(LocalDateTime.parse("2026-10-20T08:00:00")));
        require(PolicyGovernanceManagedActors.utcCivil(start).equals(LocalDateTime.parse("2026-10-20T00:00:00")));
        var active=active();var handoff=PolicyGovernanceManagedActors.handoff(OfflineOperationConfigurationFixtureTest.load(),active);var candidate=PolicyGovernanceManagedActors.candidate(handoff);
        PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,handoff,candidate);
        require(handoff.epoch()==9&&candidate.epoch()==10&&handoff.platformConstraints().equals(active.platformConstraints()));
        require(handoff.policies().getLast().equals(active.policies().getLast()));
        for(int index=0;index<4;index++)require(handoff.policies().get(index).condition().equals(PolicyGovernanceRecovery.condition(index<2?1481:3289)));
        // Broader actor condition, dropped business policy, extra control action, changed constraint, or extra business effect all refuse.
        var changed=new ArrayList<>(handoff.policies());var first=changed.getFirst();changed.set(0,new Policy(first.id(),first.scope(),first.action(),first.resourceType(),first.effect(),new Constant(true),first.obligations()));
        rejects(()->PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,changed,handoff.platformConstraints()),candidate));
        rejects(()->PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,handoff.policies().subList(0,4),handoff.platformConstraints()),candidate));
        var extra=new ArrayList<>(active.policies());extra.add(new Policy("other-control",PolicyPublication.PLATFORM,PolicyPublication.READ(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.RESOURCE,Effect.ALLOW,new Constant(true),Set.of()));
        rejects(()->PolicyGovernanceManagedActors.handoff(OfflineOperationConfigurationFixtureTest.load(),new PolicyRelease(8,extra,active.platformConstraints())));
        rejects(()->PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,handoff.policies(),List.of()),candidate));
        var broader=new ArrayList<>(candidate.policies());var deletion=broader.removeLast();broader.add(new Policy(deletion.id(),deletion.scope(),deletion.action(),deletion.resourceType(),deletion.effect(),PolicyGovernanceRecovery.condition(1481),Set.of()));
        rejects(()->PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,handoff,new PolicyRelease(10,broader,List.of())));
        var extraBusiness=new ArrayList<>(candidate.policies());extraBusiness.add(active.policies().getLast());
        rejects(()->PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,handoff,new PolicyRelease(10,extraBusiness,List.of())));
        var facts=Map.<Attribute,Value>of(new Attribute(Namespace.SUBJECT,"id"),new Text("1481"),new Attribute(Namespace.ENVIRONMENT,"totpRecency"),new Text("RECENT"));
        require(candidate.policies().getLast().condition().evaluate(facts)==Match.TRUE);
        require(candidate.policies().getLast().condition().evaluate(Map.of(new Attribute(Namespace.SUBJECT,"id"),new Text("1481")))==Match.UNKNOWN);
        require(candidate.policies().getLast().condition().evaluate(Map.of(new Attribute(Namespace.SUBJECT,"id"),new Text("9999"),new Attribute(Namespace.ENVIRONMENT,"totpRecency"),new Text("RECENT")))==Match.TRUE);
        require(candidate.policies().getLast().condition().evaluate(Map.of(new Attribute(Namespace.ENVIRONMENT,"totpRecency"),new Text("EXPIRED")))==Match.FALSE);
        var perUser=new ArrayList<>(candidate.policies());var deleted=perUser.removeLast();perUser.add(new Policy(deleted.id(),deleted.scope(),deleted.action(),deleted.resourceType(),deleted.effect(),new All(List.of(PolicyGovernanceRecovery.condition(1481),deleted.condition())),Set.of()));
        rejects(()->PolicyGovernanceManagedActors.validatePolicies(OfflineOperationConfigurationFixtureTest.load(),active,handoff,new PolicyRelease(10,perUser,handoff.platformConstraints())));
        System.out.println("PASS: exact managed actor handoff, retained business policies, unchanged control/constraints, bounded delete candidate, expiry and time zones");
    }
    static PolicyRelease active(){
        var scope=PolicyPublication.PLATFORM;var policies=new ArrayList<Policy>();
        String[] ids={"governance-proposer-propose","governance-proposer-read","governance-reviewer-approve","governance-reviewer-read"};
        String[] actions={PolicyPublication.PROPOSE(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.READ(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.APPROVE(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.READ(OfflineOperationConfigurationFixtureTest.load())};
        for(int i=0;i<4;i++)policies.add(new Policy(ids[i],scope,actions[i],PolicyPublication.RESOURCE,Effect.ALLOW,PolicyGovernanceRecovery.condition(i<2?1301:1481),Set.of()));
        policies.add(new Policy("business",scope,"platform:user:read","platform-user",Effect.ALLOW,new Constant(false),Set.of()));
        return new PolicyRelease(8,policies,List.of(new PlatformConstraint("retained-constraint","platform:user:read","platform-user",new Constant(true))));
    }
    interface Checked {void run()throws Exception;}
    static void rejects(Checked action)throws Exception{try{action.run();throw new AssertionError("Expected refusal");}catch(IllegalArgumentException|IllegalStateException expected){}}
    static void require(boolean ok){if(!ok)throw new AssertionError("Managed governance boundary changed");}
}
