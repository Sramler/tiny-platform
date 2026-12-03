package com.tiny.platform.accesscontrol.domain.pbac;

import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

class SourceAuthorizationTest {
    private static final Instant NOW=Instant.parse("2026-10-27T00:00:00Z");
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final String ACTION="access:api-endpoint:view", RESOURCE="api-endpoint";
    private static final Attribute ID=new Attribute(Namespace.RESOURCE,"id");
    private final PolicyDecisionPoint pdp=new PolicyDecisionPoint();
    private Grant grant(String id,Condition condition,SourceAuthorization authorization){return new Grant(id,id,"1481",SCOPE,ACTION,RESOURCE,condition,NOW.minusSeconds(1),NOW.plusSeconds(60),authorization);}
    private Policy policy(String id,Effect effect,Condition condition,Set<String> obligations){return new Policy(id,SCOPE,ACTION,RESOURCE,effect,condition,obligations);}
    private Request request(Map<Attribute,Value> facts){return new Request("1481",SCOPE,SCOPE,ACTION,RESOURCE,true,facts,NOW);}
    private Decision decide(List<Grant> grants,List<Policy> policies,Map<Attribute,Value> facts,Set<String> obligations){return pdp.evaluate(request(facts),grants,policies,List.of(),obligations);}

    @Test void explicitActivationReplacesDuplicatedPositiveButNotSourceConditionsOrDenies(){
        var condition=new Equal(ID,new Text("21295"));
        var grant=grant("source",condition,new SourceAuthorization("activation:1",SCOPE,ACTION,RESOURCE,List.of()));
        assertEquals(Outcome.ALLOW,decide(List.of(grant),List.of(),Map.of(ID,new Text("21295")),Set.of()).outcome());
        assertEquals(Outcome.NOT_APPLICABLE,decide(List.of(grant),List.of(),Map.of(ID,new Text("99")),Set.of()).outcome());
        assertEquals(Outcome.INDETERMINATE,decide(List.of(grant),List.of(),Map.of(),Set.of()).outcome());
        assertEquals(Outcome.DENY,decide(List.of(grant),List.of(policy("deny",Effect.DENY,new Constant(true),Set.of())),Map.of(ID,new Text("21295")),Set.of()).outcome());
        assertEquals(Outcome.NOT_APPLICABLE,decide(List.of(grant("unactivated",new Constant(true),null)),List.of(),Map.of(),Set.of()).outcome());
    }

    @Test void migratedPositiveSetPreservesUnknownAndAllMatchedObligations(){
        var one=policy("one",Effect.ALLOW,new Constant(true),Set.of("audit"));
        var two=policy("two",Effect.ALLOW,new Equal(ID,new Text("21295")),Set.of("approval"));
        var source=grant("source",new Constant(true),new SourceAuthorization("activation:1",SCOPE,ACTION,RESOURCE,List.of(one,two)));
        assertEquals(Outcome.INDETERMINATE,decide(List.of(source),List.of(),Map.of(),Set.of("audit","approval")).outcome());
        assertEquals(Outcome.INDETERMINATE,decide(List.of(source),List.of(),Map.of(ID,new Text("21295")),Set.of("audit")).outcome());
        var allowed=decide(List.of(source),List.of(),Map.of(ID,new Text("21295")),Set.of("audit","approval"));
        assertEquals(Set.of("audit","approval"),allowed.obligations());
        assertTrue(allowed.policyIds().containsAll(Set.of("one","two","activation:1")));
    }

    @Test void migrationKeepsObjectOutcomesForAllSourcesAndPublishedAllowBranches(){
        var allow=List.of(policy("one",Effect.ALLOW,new Equal(ID,new Text("21295")),Set.of()),policy("two",Effect.ALLOW,new Constant(false),Set.of()));
        var legacy=List.of(grant("a",new Constant(true),null),grant("b",new Equal(ID,new Text("2")),null));
        var migrated=legacy.stream().map(g->new Grant(g.id(),g.sourceId(),g.subjectId(),g.scope(),g.action(),g.resourceType(),g.condition(),g.startsAt(),g.endsAt(),new SourceAuthorization("activation:"+g.id(),SCOPE,ACTION,RESOURCE,allow))).toList();
        for(var facts:List.<Map<Attribute,Value>>of(Map.of(),Map.of(ID,new Text("21295")),Map.of(ID,new Text("2")),Map.of(ID,new Text("3")))){
            assertEquals(decide(legacy,allow,facts,Set.of()).outcome(),decide(migrated,List.of(),facts,Set.of()).outcome());
        }
    }

    @Test void activationCannotCrossActionOrContainDenyAndStillHonoursTimeAndPlatformBoundary(){
        var foreign=new Policy("other",SCOPE,"access:api-endpoint:edit",RESOURCE,Effect.ALLOW,new Constant(true),Set.of());
        assertThrows(IllegalArgumentException.class,()->grant("source",new Constant(true),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of(foreign))));
        assertThrows(IllegalArgumentException.class,()->new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of(policy("deny",Effect.DENY,new Constant(true),Set.of()))));
        var grant=grant("source",new Constant(true),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of()));
        var expired=new Request("1481",SCOPE,SCOPE,ACTION,RESOURCE,true,Map.of(),NOW.plusSeconds(60));
        assertEquals(Outcome.NOT_APPLICABLE,pdp.evaluate(expired,List.of(grant),List.of(),List.of(),Set.of()).outcome());
        assertEquals(Outcome.DENY,pdp.evaluate(request(Map.of()),List.of(grant),List.of(),List.of(new PlatformConstraint("boundary",ACTION,RESOURCE,new Constant(true))),Set.of()).outcome());
    }

    @Test void delegatedRangePreservesKnownnessAndRefusesUnexecutableObligations(){
        var unknown=policy("unknown",Effect.ALLOW,new Equal(ID,new Text("21295")),Set.of());
        var source=grant("source",new Constant(true),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of(policy("true",Effect.ALLOW,new Constant(true),Set.of()),unknown)));
        var release=new PolicyRelease(13,List.of(),List.of());
        var range=GrantRangeLimits.effectiveGrants(SCOPE,ACTION,RESOURCE,List.of(source),release).getFirst();
        assertEquals(Match.UNKNOWN,range.evaluate(Map.of()));
        assertEquals(Match.TRUE,range.evaluate(Map.of(ID,new Text("21295"))));
        var obligated=grant("source",new Constant(true),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of(policy("obligation",Effect.ALLOW,new Constant(true),Set.of("approval")))));
        assertTrue(GrantRangeLimits.effectiveGrants(SCOPE,ACTION,RESOURCE,List.of(obligated),release).isEmpty());
    }
    @Test void navigationUsesSameActivationButConditionalHintNeverBecomesExecutionAllow(){
        var projection=new NavigationDependencyProjection();
        var source=grant("source",new Equal(ID,new Text("21295")),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of()));
        assertEquals(NavigationDependencyProjection.State.CONDITIONAL,projection.assess(request(Map.of()),List.of(source),List.of(),List.of()));
        assertEquals(Outcome.INDETERMINATE,decide(List.of(source),List.of(),Map.of(),Set.of()).outcome());
        assertEquals(NavigationDependencyProjection.State.PRESENT,projection.assess(request(Map.of(ID,new Text("21295"))),List.of(source),List.of(),List.of()));
        assertEquals(NavigationDependencyProjection.State.POLICY_DENIED,projection.assess(request(Map.of(ID,new Text("21295"))),List.of(source),List.of(policy("deny",Effect.DENY,new Constant(true),Set.of())),List.of()));
    }

    @Test void missingSourceRetainsPublishedDiagnosticsAndUnknownWithoutExecutingObligations(){
        var allowed=policy("visible-rule",Effect.ALLOW,new Constant(true),Set.of("approval"));
        var absent=decide(List.of(),List.of(allowed),Map.of(),Set.of());
        assertEquals(Outcome.NOT_APPLICABLE,absent.outcome());
        assertEquals(Set.of("visible-rule"),absent.policyIds());
        assertTrue(absent.obligations().isEmpty());
        var unknown=policy("unknown",Effect.ALLOW,new Equal(ID,new Text("21295")),Set.of());
        assertEquals(Outcome.INDETERMINATE,decide(List.of(),List.of(unknown),Map.of(),Set.of()).outcome());
        var falseSource=grant("false",new Constant(false),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of(unknown)));
        assertEquals(Outcome.INDETERMINATE,decide(List.of(falseSource),List.of(),Map.of(),Set.of()).outcome());
    }

    @Test void mixedSourceKeepsLegacyUnknownAndObligationsEvenWhenActivatedSourceMatches(){
        var activated=grant("activated",new Constant(true),new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,List.of()));
        var legacy=grant("legacy",new Constant(false),null);
        var unknown=policy("unknown",Effect.ALLOW,new Equal(ID,new Text("21295")),Set.of());
        assertEquals(Outcome.INDETERMINATE,decide(List.of(activated,legacy),List.of(unknown),Map.of(),Set.of()).outcome());
        var obligation=policy("obligation",Effect.ALLOW,new Constant(true),Set.of("approval"));
        assertEquals(Outcome.INDETERMINATE,decide(List.of(activated,legacy),List.of(obligation),Map.of(),Set.of()).outcome());
    }

}
