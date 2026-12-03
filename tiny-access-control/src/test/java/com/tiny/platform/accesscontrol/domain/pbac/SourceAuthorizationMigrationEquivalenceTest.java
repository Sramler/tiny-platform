package com.tiny.platform.accesscontrol.domain.pbac;

import static org.junit.jupiter.api.Assertions.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;

/** Complete three-valued migration differential; published denies remain outside source positives. */
class SourceAuthorizationMigrationEquivalenceTest {
    private static final Instant NOW=Instant.parse("2026-10-27T00:00:00Z");
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final String ACTION="access:api-endpoint:view",RESOURCE="api-endpoint";
    private static final Attribute ABSENT=new Attribute(Namespace.RESOURCE,"unavailable");
    private static final List<Condition> VALUES=List.of(new Constant(true),new Constant(false),new Equal(ABSENT,new Text("required")));
    private final PolicyDecisionPoint pdp=new PolicyDecisionPoint();
    private final Request request=new Request("1481",SCOPE,SCOPE,ACTION,RESOURCE,true,Map.of(),NOW);

    @Test void allSourcePositiveDenyAndObligationCombinationsPreserveDecision(){
        int cases=0;
        for(int sourceA=0;sourceA<3;sourceA++)for(int sourceB=0;sourceB<3;sourceB++)
        for(int allowA=0;allowA<3;allowA++)for(int allowB=0;allowB<3;allowB++)
        for(int deny=0;deny<3;deny++)for(int obligationMask=0;obligationMask<4;obligationMask++)
        for(int executableMask=0;executableMask<4;executableMask++){
            var originalSources=List.of(grant("source-a",VALUES.get(sourceA),null,NOW.plusSeconds(60)),grant("source-b",VALUES.get(sourceB),null,NOW.plusSeconds(60)));
            var positives=List.of(policy("allow-a",Effect.ALLOW,VALUES.get(allowA),(obligationMask&1)!=0?Set.of("review"):Set.of()),
                policy("allow-b",Effect.ALLOW,VALUES.get(allowB),(obligationMask&2)!=0?Set.of("audit"):Set.of()));
            var prohibition=policy("deny",Effect.DENY,VALUES.get(deny),Set.of());
            var originalPolicies=new ArrayList<>(positives);originalPolicies.add(prohibition);
            var capabilities=new HashSet<String>();if((executableMask&1)!=0)capabilities.add("review");if((executableMask&2)!=0)capabilities.add("audit");
            var migratedSources=originalSources.stream().map(g->grant(g.id(),g.condition(),new SourceAuthorization("migration:"+g.id(),SCOPE,ACTION,RESOURCE,positives),g.endsAt())).toList();
            var before=pdp.evaluate(request,originalSources,originalPolicies,List.of(),capabilities);
            var after=pdp.evaluate(request,migratedSources,List.of(prohibition),List.of(),capabilities);
            String scenario="sources="+sourceA+","+sourceB+" allows="+allowA+","+allowB+" deny="+deny+" obligations="+obligationMask+" executable="+executableMask;
            assertEquals(before.outcome(),after.outcome(),scenario);
            assertEquals(before.reason(),after.reason(),scenario);
            assertEquals(before.obligations(),after.obligations(),scenario);
            assertEquals(before.grantIds(),after.grantIds(),scenario);
            cases++;
        }
        assertEquals(3888,cases);
    }

    @Test void absentAndExpiredSourcesCannotBeActivatedByHistoricalRules(){
        for(var allow:VALUES)for(var deny:VALUES){
            var positive=policy("allow",Effect.ALLOW,allow,Set.of("review"));
            var prohibition=policy("deny",Effect.DENY,deny,Set.of());
            var expiredOriginal=grant("expired",new Constant(true),null,NOW);
            var expiredMigrated=grant("expired",new Constant(true),new SourceAuthorization("migration:expired",SCOPE,ACTION,RESOURCE,List.of(positive)),NOW);
            for(var beforeSources:List.of(List.<Grant>of(),List.of(expiredOriginal))){
                var afterSources=beforeSources.isEmpty()?List.<Grant>of():List.of(expiredMigrated);
                var before=pdp.evaluate(request,beforeSources,List.of(positive,prohibition),List.of(),Set.of("review"));
                var after=pdp.evaluate(request,afterSources,List.of(prohibition),List.of(),Set.of("review"));
                assertNotEquals(Outcome.ALLOW,before.outcome());
                assertNotEquals(Outcome.ALLOW,after.outcome());
                assertTrue(before.obligations().isEmpty());assertTrue(after.obligations().isEmpty());
            }
        }
    }
    private static Grant grant(String id,Condition condition,SourceAuthorization proof,Instant end){return new Grant(id,id,"1481",SCOPE,ACTION,RESOURCE,condition,NOW.minusSeconds(1),end,proof);}
    private static Policy policy(String id,Effect effect,Condition condition,Set<String> obligations){return new Policy(id,SCOPE,ACTION,RESOURCE,effect,condition,obligations);}
}
