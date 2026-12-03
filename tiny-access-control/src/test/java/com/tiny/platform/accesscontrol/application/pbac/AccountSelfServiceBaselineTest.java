package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Rules are test data; the production snapshot contains no action list or default predicate. */
class AccountSelfServiceBaselineTest {
    private static final String ACTION="test:avatar:read", RESOURCE="avatar";
    private static final PolicyModel.Attribute SUBJECT=new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),
        TARGET=new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId");
    private static final PolicyModel.Scope SCOPE=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
    private static final Instant NOW=Instant.parse("2026-10-31T12:00:00Z");
    private AccountBaselineSnapshot configuration(long revision, boolean enabled, PolicyModel.Condition condition) {
        return new AccountBaselineSnapshot("SELF_SERVICE",SCOPE.kind(),revision,"a".repeat(64),enabled,
            List.of(new AccountBaselineSnapshot.Rule(ACTION,RESOURCE,condition)));
    }
    private PolicyModel.Decision decide(AccountBaselineSnapshot baseline,String target,List<PolicyModel.Policy> policies) {
        var release=baseline.effectiveRelease(new PolicyRelease(1,policies,List.of()),SCOPE,Set.of(ACTION));
        var request=new PolicyModel.Request("11",SCOPE,SCOPE,ACTION,RESOURCE,true,
            Map.of(SUBJECT,new PolicyModel.Text("11"),TARGET,new PolicyModel.Text(target)),NOW);
        return new PolicyDecisionPoint().evaluate(request,baseline.grants(11,SCOPE,Set.of(ACTION),NOW.minusSeconds(1),NOW.plusSeconds(30)),release.policies(),release.platformConstraints(),Set.of());
    }
    @Test void configuredOwnerConditionNeedsNoRoleAndRejectsOtherTargets() {
        var baseline=configuration(1,true,new PolicyModel.Same(SUBJECT,TARGET));
        assertEquals(PolicyModel.Outcome.ALLOW,decide(baseline,"11",List.of()).outcome());
        assertNotEquals(PolicyModel.Outcome.ALLOW,decide(baseline,"12",List.of()).outcome());
    }
    @Test void customerConditionChangesBehaviorWithoutAnySnapshotCodeChange() {
        var configured=configuration(2,true,new PolicyModel.Equal(TARGET,new PolicyModel.Text("12")));
        assertNotEquals(PolicyModel.Outcome.ALLOW,decide(configured,"11",List.of()).outcome());
        assertEquals(PolicyModel.Outcome.ALLOW,decide(configured,"12",List.of()).outcome());
    }
    @Test void publishedDenyRemainsEffective() {
        var condition=new PolicyModel.Same(SUBJECT,TARGET);
        var deny=new PolicyModel.Policy("deny",SCOPE,ACTION,RESOURCE,PolicyModel.Effect.DENY,condition,Set.of());
        assertEquals(PolicyModel.Outcome.DENY,decide(configuration(1,true,condition),"11",List.of(deny)).outcome());
    }
    @Test void disabledOrUnconfiguredActionCannotGenerateAGrant() {
        var disabled=configuration(2,false,new PolicyModel.Constant(true));
        assertTrue(disabled.select("PLATFORM",Set.of(ACTION)).isEmpty());
        assertThrows(IllegalArgumentException.class,()->disabled.grants(11,SCOPE,Set.of(ACTION),NOW,NOW.plusSeconds(1)));
        assertThrows(IllegalArgumentException.class,()->configuration(1,true,new PolicyModel.Constant(true)).grants(11,SCOPE,Set.of("test:account:delete"),NOW,NOW.plusSeconds(1)));
    }
    @Test void revisionAndDigestChangeOriginalSourceProof() {
        var before=configuration(1,true,new PolicyModel.Constant(true));
        var after=configuration(2,true,new PolicyModel.Constant(true));
        assertNotEquals(before.proof(),after.proof());
        assertNotEquals(before.grants(11,SCOPE,Set.of(ACTION),NOW,NOW.plusSeconds(1)).getFirst().sourceId(),after.grants(11,SCOPE,Set.of(ACTION),NOW,NOW.plusSeconds(1)).getFirst().sourceId());
        var otherDigest=new AccountBaselineSnapshot(before.family(),before.scopeKind(),before.revision(),"b".repeat(64),true,before.rules());
        assertNotEquals(before.proof(),otherDigest.proof());
    }
    @Test void scopeAndDuplicateRulesFailClosed() {
        var before=configuration(1,true,new PolicyModel.Constant(true));
        assertThrows(IllegalArgumentException.class,()->before.select("TENANT",Set.of(ACTION)));
        assertThrows(IllegalArgumentException.class,()->new AccountBaselineSnapshot("SELF_SERVICE",SCOPE.kind(),1,"a".repeat(64),true,List.of(before.rules().getFirst(),before.rules().getFirst())));
        assertThrows(IllegalArgumentException.class,()->new AccountBaselineSnapshot("SELF_SERVICE",SCOPE.kind(),1,"a".repeat(64),true,List.of()));
    }
}
