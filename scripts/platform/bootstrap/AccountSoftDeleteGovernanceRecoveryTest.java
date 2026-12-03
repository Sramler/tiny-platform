import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.*;
import java.util.*;

/** Pure workload boundaries and exact subject conditions, with no credential or database access. */
public final class AccountSoftDeleteGovernanceRecoveryTest {
    static final Instant NOW=Instant.parse("2026-10-20T00:00:00Z");
    static AccountSoftDeleteGovernanceRecovery.Plan plan(long proposer,long reviewer,long epoch,Instant start,Instant end){String hash="a".repeat(64);return new AccountSoftDeleteGovernanceRecovery.Plan("00000000-0000-0000-0000-000000000001","operator","approved-ticket","server","tiny_web",proposer,reviewer,epoch,hash,hash,"00000000-0000-0000-0000-000000000002",hash,hash,hash,hash,AccountSoftDeleteGovernanceRecovery.STORED_TIME_ZONE,start,end,3295,hash);}
    public static void main(String[] args)throws Exception {
        AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,11,NOW,NOW.plusSeconds(1800)),NOW,true);
        rejects(()->AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,1481,11,NOW,NOW.plusSeconds(1800)),NOW,true));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,10,NOW,NOW.plusSeconds(1800)),NOW,true));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,11,NOW,NOW.plusSeconds(1801)),NOW,true));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,11,NOW,NOW.plusSeconds(10)),NOW.plusSeconds(10),true));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,11,NOW.plusSeconds(1),NOW.plusSeconds(10)),NOW,true));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,11,NOW,NOW.plusNanos(1)),NOW,true));
        // Expired credentials cannot be revived, but offline permanent revocation must remain possible.
        AccountSoftDeleteGovernanceRecovery.validatePlan(plan(1481,3289,11,NOW,NOW.plusSeconds(10)),NOW.plusSeconds(100),false);
        require(AccountSoftDeleteGovernanceRecovery.storedCivil(NOW).equals(LocalDateTime.parse("2026-10-20T08:00:00")));
        require(AccountSoftDeleteGovernanceRecovery.utcCivil(NOW).equals(LocalDateTime.parse("2026-10-20T00:00:00")));
        require(AccountSoftDeleteGovernanceRecovery.storedCivil(NOW).atZone(ZoneId.of(AccountSoftDeleteGovernanceRecovery.STORED_TIME_ZONE)).toInstant().equals(NOW));
        var condition=AccountSoftDeleteGovernanceRecovery.condition(1);var subject=new Attribute(Namespace.SUBJECT,"id");
        require(condition.evaluate(Map.of(subject,new Text("1")))==Match.TRUE);
        require(condition.evaluate(Map.of(subject,new Text("2")))==Match.FALSE);
        require(condition.evaluate(Map.of())==Match.UNKNOWN);
        var canonical=PlatformUserCreateInitialization.CODEC.decodeCondition(AccountSoftDeleteGovernanceRecovery.canonicalCondition(1).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        require(canonical.equals(condition));
        var scope=new Scope(ScopeKind.PLATFORM,"platform");
        var control=new Policy("control",scope,PolicyPublication.PROPOSE(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.RESOURCE,Effect.ALLOW,condition,Set.of());
        var active=new PolicyRelease(8,List.of(control),List.of());
        AccountSoftDeleteGovernanceRecovery.unchangedControl(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,List.of(control),List.of()));
        rejects(()->AccountSoftDeleteGovernanceRecovery.unchangedControl(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,List.of(),List.of())));
        var weaker=new Policy("control",scope,PolicyPublication.PROPOSE(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.RESOURCE,Effect.ALLOW,new Constant(true),Set.of());
        rejects(()->AccountSoftDeleteGovernanceRecovery.unchangedControl(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,List.of(weaker),List.of())));
        var base=PlatformUserCreateInitialization.CODEC.decode(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(args[0])));
        var candidate=PlatformUserCreateInitialization.CODEC.decode(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(args[1])));
        AccountSoftDeleteGovernanceRecovery.validateCandidate(OfflineOperationConfigurationFixtureTest.load(),base,candidate,3295);
        var missing=new ArrayList<Policy>(candidate.policies());missing.remove(missing.size()-1);
        rejects(()->AccountSoftDeleteGovernanceRecovery.validateCandidate(OfflineOperationConfigurationFixtureTest.load(),base,new PolicyRelease(12,missing,candidate.platformConstraints()),3295));
        var widened=new ArrayList<Policy>(candidate.policies());var last=widened.remove(widened.size()-1);
        widened.add(new Policy(last.id(),last.scope(),last.action(),last.resourceType(),last.effect(),new Constant(true),last.obligations()));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validateCandidate(OfflineOperationConfigurationFixtureTest.load(),base,new PolicyRelease(12,widened,candidate.platformConstraints()),3295));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validateCandidate(OfflineOperationConfigurationFixtureTest.load(),base,new PolicyRelease(13,candidate.policies(),candidate.platformConstraints()),3295));
        rejects(()->AccountSoftDeleteGovernanceRecovery.validateCandidate(OfflineOperationConfigurationFixtureTest.load(),base,candidate,3296));
        rejects(()->AccountSoftDeleteGovernanceRecovery.deletionPolicy(1481));
        rejects(()->AccountSoftDeleteGovernanceRecovery.deletionPolicy(3289));
        System.out.println("PASS: recovery lifetime, subject, control-policy and exact single-target candidate boundaries");
    }
    interface Checked {void run()throws Exception;}
    static void rejects(Checked action)throws Exception{try{action.run();throw new AssertionError("Expected recovery refusal");}catch(IllegalArgumentException|IllegalStateException expected){}}
    static void require(boolean ok){if(!ok)throw new AssertionError("Recovery condition widened");}
}
