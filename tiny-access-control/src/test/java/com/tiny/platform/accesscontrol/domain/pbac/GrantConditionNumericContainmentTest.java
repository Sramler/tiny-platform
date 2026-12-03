package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;

class GrantConditionNumericContainmentTest {
    private final Attribute amount=new Attribute(Namespace.RESOURCE,"amount");
    private Compare compare(Comparison operator,long value){return new Compare(amount,operator,new IntegerValue(value));}
    private boolean covered(Condition proposed,Condition limit){return GrantConditionContainment.covered(proposed,List.of(limit),Map.of());}
    @Test void narrowerIntegerRangesAndEqualityAreProvable(){
        assertTrue(covered(compare(Comparison.GTE,5),compare(Comparison.GT,0)));
        assertFalse(covered(compare(Comparison.GTE,0),compare(Comparison.GT,0)));
        assertTrue(covered(new Equal(amount,new IntegerValue(7)),compare(Comparison.LTE,10)));
        var singleton=new All(List.of(compare(Comparison.GTE,7),compare(Comparison.LTE,7)));
        assertTrue(covered(singleton,new Equal(amount,new IntegerValue(7))));
        assertTrue(covered(compare(Comparison.LT,7),new Not(new Equal(amount,new IntegerValue(7)))));
    }
    @Test void strictLongBoundsCannotOverflowIntoAnAllow(){
        assertFalse(covered(compare(Comparison.GTE,Long.MIN_VALUE),compare(Comparison.GT,Long.MIN_VALUE)));
        assertFalse(covered(compare(Comparison.LTE,Long.MAX_VALUE),compare(Comparison.LT,Long.MAX_VALUE)));
        assertTrue(covered(compare(Comparison.GT,Long.MAX_VALUE),compare(Comparison.LT,Long.MIN_VALUE)),"Empty integer range has no allowed counterexample");
        assertTrue(covered(new Not(compare(Comparison.GTE,Long.MAX_VALUE)),compare(Comparison.LT,Long.MAX_VALUE)));
    }
    @Test void missingWrongTypeAndDifferentAttributesDoNotProveARestrictedRange(){
        assertFalse(covered(new Constant(true),compare(Comparison.GTE,0)));
        assertFalse(covered(new Equal(amount,new Text("7")),compare(Comparison.GTE,0)));
        assertFalse(covered(new Compare(new Attribute(Namespace.RESOURCE,"other"),Comparison.GT,new IntegerValue(7)),compare(Comparison.GT,0)));
        assertFalse(covered(new Same(amount,amount),compare(Comparison.GTE,0)));
    }
    @Test void unionsMustKeepEveryBranchWithinTheSameLimit(){
        assertTrue(covered(new Any(List.of(compare(Comparison.GTE,5),new Equal(amount,new IntegerValue(2)))),compare(Comparison.GTE,0)));
        assertFalse(covered(new Any(List.of(compare(Comparison.GTE,5),new Constant(true))),compare(Comparison.GTE,0)));
    }
    @Test void activatedSourceRangeStillIncludesPublishedDenyAndPlatformConstraints(){
        var scope=new Scope(ScopeKind.PLATFORM,"platform");String action="business:entry:read",resource="entry";
        var now=java.time.Instant.parse("2026-10-31T00:00:00Z");
        var source=new Grant("g","s","7",scope,action,resource,compare(Comparison.GTE,0),now.minusSeconds(1),now.plusSeconds(60),new SourceAuthorization("proof",scope,action,resource,List.of()));
        var release=new PolicyRelease(1,List.of(new Policy("deny",scope,action,resource,Effect.DENY,compare(Comparison.GT,100),Set.of())),List.of(new PlatformConstraint("platform-bound",action,resource,compare(Comparison.LT,0))));
        var limits=GrantRangeLimits.effectiveGrants(scope,action,resource,List.of(source),release);
        var narrow=new All(List.of(compare(Comparison.GTE,10),compare(Comparison.LTE,20)));
        assertTrue(GrantConditionContainment.covered(narrow,limits,Map.of()));
        assertFalse(GrantConditionContainment.covered(compare(Comparison.GTE,10),limits,Map.of()));
        var pdp=new PolicyDecisionPoint();
        for(long value:new long[]{-1,0,10,20,100,101}){
            var facts=Map.<Attribute,Value>of(amount,new IntegerValue(value));
            if(narrow.evaluate(facts)==Match.TRUE)assertEquals(Outcome.ALLOW,pdp.evaluate(new Request("7",scope,scope,action,resource,true,facts,now),List.of(source),release.policies(),release.platformConstraints(),Set.of()).outcome());
        }
    }
    @Test void provedPairsHaveNoCounterexampleOverBoundaryValuesAndUnknownFacts(){
        var atoms=new ArrayList<Condition>();
        for(long value:new long[]{Long.MIN_VALUE,-1,0,1,Long.MAX_VALUE}){
            atoms.add(new Equal(amount,new IntegerValue(value)));
            for(var op:Comparison.values()){atoms.add(compare(op,value));atoms.add(new Not(compare(op,value)));}
        }
        var probes=new ArrayList<Map<Attribute,Value>>();probes.add(Map.of());probes.add(Map.of(amount,new Text("0")));probes.add(Map.of(amount,new Flag(true)));
        for(long value:new long[]{Long.MIN_VALUE,Long.MIN_VALUE+1,-2,-1,0,1,2,Long.MAX_VALUE-1,Long.MAX_VALUE})probes.add(Map.of(amount,new IntegerValue(value)));
        for(var proposed:atoms)for(var limit:atoms)if(covered(proposed,limit))for(var facts:probes)
            if(proposed.evaluate(facts)==Match.TRUE)assertEquals(Match.TRUE,limit.evaluate(facts),()->proposed+" exceeds "+limit+" at "+facts);
    }
}
