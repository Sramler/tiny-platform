package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SourceAuthorizationMigrationTest {
    private static final Scope PLATFORM=new Scope(ScopeKind.PLATFORM,"platform");
    private SourceAuthorizationMigration.Source source(String action) {
        return new SourceAuthorizationMigration.Source(500,1040,200,0,action,"{\"kind\":\"constant\",\"value\":true}",0,1,1);
    }
    private Policy policy(String id,Scope scope,String action,Effect effect,Condition condition,Set<String> obligations) {
        return new Policy(id,scope,action,"api-endpoint",effect,condition,obligations);
    }
    @Test void migratesWholeActionUnionWithoutDroppingSubjectsUnknownOrObligations() {
        var actor=new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("1481"));
        var object=new Equal(new Attribute(Namespace.RESOURCE,"owner"),new Text("123"));
        var first=policy("explicit-source-1",PLATFORM,"access:api-endpoint:edit",Effect.ALLOW,actor,Set.of("audit"));
        var second=policy("other-original-source",PLATFORM,"access:api-endpoint:edit",Effect.ALLOW,object,Set.of());
        var deny=policy("deny",PLATFORM,"access:api-endpoint:edit",Effect.DENY,new Constant(true),Set.of());
        var result=SourceAuthorizationMigration.plan(source("access:api-endpoint:edit"),new PolicyRelease(13,List.of(first,second,deny),List.of()),false).orElseThrow();
        assertEquals(List.of(first,second),result.authorization().allowPolicies());
        assertEquals(Match.UNKNOWN,result.authorization().allowPolicies().get(1).condition().evaluate(Map.of()));
        assertEquals(Set.of("audit"),result.authorization().allowPolicies().getFirst().obligations());
    }
    @Test void missingCoverageAndWrongScopeStayInactive() {
        var other=policy("tenant",new Scope(ScopeKind.TENANT,"7"),"access:api-endpoint:edit",Effect.ALLOW,new Constant(true),Set.of());
        assertTrue(SourceAuthorizationMigration.plan(source("access:api-endpoint:edit"),new PolicyRelease(13,List.of(other),List.of()),false).isEmpty());
    }
    @Test void explicitNativeReceiptSourceMayActivateWithoutDuplicatingAllow() {
        var source=new SourceAuthorizationMigration.Source(52150,1040,20721,0,"access:api-endpoint:view","{\"kind\":\"constant\",\"value\":true}",0,1,1);
        var result=SourceAuthorizationMigration.plan(source,new PolicyRelease(13,List.of(),List.of()),true).orElseThrow();
        assertTrue(result.authorization().allowPolicies().isEmpty());
        assertEquals("access:api-endpoint:view",result.authorization().action());
        assertEquals(PLATFORM,result.authorization().scope());
        assertEquals("api-endpoint",result.authorization().resourceType());
    }
    @Test void nativeActivationRejectsUnreviewedSourceAndGenerationDrift() {
        assertThrows(IllegalStateException.class,()->SourceAuthorizationMigration.plan(source("access:api-endpoint:view"),new PolicyRelease(13,List.of(),List.of()),true));
        var revoked=new SourceAuthorizationMigration.Source(52150,1040,20721,0,"access:api-endpoint:view","{\"kind\":\"constant\",\"value\":true}",0,2,1);
        assertThrows(IllegalStateException.class,()->SourceAuthorizationMigration.plan(revoked,new PolicyRelease(13,List.of(),List.of()),true));
    }
    @Test void actionResourceAmbiguityRefusesMigration() {
        var a=policy("a",PLATFORM,"access:api-endpoint:edit",Effect.ALLOW,new Constant(true),Set.of());
        var b=new Policy("b",PLATFORM,"access:api-endpoint:edit","wrong-resource",Effect.ALLOW,new Constant(true),Set.of());
        assertThrows(IllegalStateException.class,()->SourceAuthorizationMigration.plan(source("access:api-endpoint:edit"),new PolicyRelease(13,List.of(a,b),List.of()),false));
    }
    @Test void retirementPreservesIndependentPoliciesAndConstraintsAndRejectsMissingMapping() {
        var all=new ArrayList<Policy>();var ids=new HashSet<String>();
        for(int i=0;i<491;i++){String id="reviewed-"+i;ids.add(id);all.add(policy(id,PLATFORM,"access:api-endpoint:edit",Effect.ALLOW,new Constant(true),Set.of()));}
        for(int i=0;i<105;i++)all.add(policy("independent-"+i,PLATFORM,"access:api-endpoint:edit",i==0?Effect.DENY:Effect.ALLOW,new Constant(true),i==0?Set.of():Set.of("audit")));
        var boundary=new PlatformConstraint("boundary","access:api-endpoint:edit","api-endpoint",new Constant(false));
        var original=new PolicyRelease(13,all,List.of(boundary));
        var next=SourceAuthorizationMigration.retire(original,ids);
        assertEquals(14,next.epoch());assertEquals(105,next.policies().size());
        assertEquals(Effect.DENY,next.policies().getFirst().effect());assertEquals(List.of(boundary),next.platformConstraints());
        assertEquals(596,original.policies().size());
        assertEquals(all.subList(491,596),next.policies());
        assertTrue(next.policies().stream().allMatch(policy->policy.obligations().equals(policy.effect()==Effect.DENY?Set.of():Set.of("audit"))));
        var missing=new HashSet<>(ids);missing.remove("reviewed-0");missing.add("not-present");
        assertThrows(IllegalStateException.class,()->SourceAuthorizationMigration.retire(original,missing));
    }
    @Test void retirementCannotConsumeDenyAndHumanBoundCannotTreatAnyUnboundedBranchAsHumanOnly() {
        var actor=new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("1481"));
        assertTrue(SourceAuthorizationMigration.humanBound(new All(List.of(actor,new Constant(true)))));
        assertFalse(SourceAuthorizationMigration.humanBound(new Any(List.of(actor,new Constant(true)))));
        assertFalse(SourceAuthorizationMigration.humanBound(new Equal(new Attribute(Namespace.SUBJECT,"id"),new Text("workload:service"))));
        var all=new ArrayList<Policy>();var ids=new HashSet<String>();
        for(int i=0;i<491;i++){String id="reviewed-"+i;ids.add(id);all.add(policy(id,PLATFORM,"access:api-endpoint:edit",i==0?Effect.DENY:Effect.ALLOW,new Constant(true),Set.of()));}
        for(int i=0;i<105;i++)all.add(policy("independent-"+i,PLATFORM,"access:api-endpoint:edit",Effect.ALLOW,new Constant(true),Set.of()));
        assertThrows(IllegalStateException.class,()->SourceAuthorizationMigration.retire(new PolicyRelease(13,all,List.of()),ids));
    }
}
