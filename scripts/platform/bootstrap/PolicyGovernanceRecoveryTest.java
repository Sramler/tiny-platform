import com.tiny.platform.accesscontrol.application.pbac.PolicyPublication;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.*;
import java.util.*;

/** Pure workload boundaries and exact subject conditions, with no credential or database access. */
public final class PolicyGovernanceRecoveryTest {
    static final Instant NOW=Instant.parse("2026-10-20T00:00:00Z");
    static PolicyGovernanceRecovery.Plan plan(long proposer,long reviewer,long epoch,Instant start,Instant end){String hash="a".repeat(64);return new PolicyGovernanceRecovery.Plan("00000000-0000-0000-0000-000000000001","operator","approved-ticket","server","tiny_web",proposer,reviewer,epoch,hash,hash,"00000000-0000-0000-0000-000000000002",hash,hash,hash,hash,PolicyGovernanceRecovery.STORED_TIME_ZONE,start,end);}
    public static void main(String[] args)throws Exception {
        PolicyGovernanceRecovery.validatePlan(plan(1,2,8,NOW,NOW.plusSeconds(1800)),NOW,true);
        rejects(()->PolicyGovernanceRecovery.validatePlan(plan(1,1,8,NOW,NOW.plusSeconds(1800)),NOW,true));
        rejects(()->PolicyGovernanceRecovery.validatePlan(plan(1,2,7,NOW,NOW.plusSeconds(1800)),NOW,true));
        rejects(()->PolicyGovernanceRecovery.validatePlan(plan(1,2,8,NOW,NOW.plusSeconds(1801)),NOW,true));
        rejects(()->PolicyGovernanceRecovery.validatePlan(plan(1,2,8,NOW,NOW.plusSeconds(10)),NOW.plusSeconds(10),true));
        rejects(()->PolicyGovernanceRecovery.validatePlan(plan(1,2,8,NOW.plusSeconds(1),NOW.plusSeconds(10)),NOW,true));
        rejects(()->PolicyGovernanceRecovery.validatePlan(plan(1,2,8,NOW,NOW.plusNanos(1)),NOW,true));
        // Expired credentials cannot be revived, but offline permanent revocation must remain possible.
        PolicyGovernanceRecovery.validatePlan(plan(1,2,8,NOW,NOW.plusSeconds(10)),NOW.plusSeconds(100),false);
        require(PolicyGovernanceRecovery.storedCivil(NOW).equals(LocalDateTime.parse("2026-10-20T08:00:00")));
        require(PolicyGovernanceRecovery.utcCivil(NOW).equals(LocalDateTime.parse("2026-10-20T00:00:00")));
        require(PolicyGovernanceRecovery.storedCivil(NOW).atZone(ZoneId.of(PolicyGovernanceRecovery.STORED_TIME_ZONE)).toInstant().equals(NOW));
        var condition=PolicyGovernanceRecovery.condition(1);var subject=new Attribute(Namespace.SUBJECT,"id");
        require(condition.evaluate(Map.of(subject,new Text("1")))==Match.TRUE);
        require(condition.evaluate(Map.of(subject,new Text("2")))==Match.FALSE);
        require(condition.evaluate(Map.of())==Match.UNKNOWN);
        var canonical=PlatformUserCreateInitialization.CODEC.decodeCondition(PolicyGovernanceRecovery.canonicalCondition(1).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        require(canonical.equals(condition));
        var scope=new Scope(ScopeKind.PLATFORM,"platform");
        var control=new Policy("control",scope,PolicyPublication.PROPOSE(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.RESOURCE,Effect.ALLOW,condition,Set.of());
        var active=new PolicyRelease(8,List.of(control),List.of());
        PolicyGovernanceRecovery.unchangedControl(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,List.of(control),List.of()));
        rejects(()->PolicyGovernanceRecovery.unchangedControl(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,List.of(),List.of())));
        var weaker=new Policy("control",scope,PolicyPublication.PROPOSE(OfflineOperationConfigurationFixtureTest.load()),PolicyPublication.RESOURCE,Effect.ALLOW,new Constant(true),Set.of());
        rejects(()->PolicyGovernanceRecovery.unchangedControl(OfflineOperationConfigurationFixtureTest.load(),active,new PolicyRelease(9,List.of(weaker),List.of())));
        System.out.println("PASS: 17 recovery workload, expiry, distinct-subject, exact-condition and control-policy boundaries");
    }
    interface Checked {void run()throws Exception;}
    static void rejects(Checked action)throws Exception{try{action.run();throw new AssertionError("Expected recovery refusal");}catch(IllegalArgumentException|IllegalStateException expected){}}
    static void require(boolean ok){if(!ok)throw new AssertionError("Recovery condition widened");}
}
