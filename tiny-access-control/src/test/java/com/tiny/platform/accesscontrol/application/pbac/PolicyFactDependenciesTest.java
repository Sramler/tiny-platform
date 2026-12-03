package com.tiny.platform.accesscontrol.application.pbac;

import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PolicyFactDependenciesTest {
    private static final Instant NOW=Instant.parse("2026-10-30T00:00:00Z"), SOURCE_UNTIL=NOW.plusSeconds(600), FACT_UNTIL=NOW.plusSeconds(1);
    private static final Scope SCOPE=new Scope(ScopeKind.PLATFORM,"platform");
    private static final String ACTION="access:role:permissions:change", RESOURCE="managed-role";
    private static final Attribute TOTP=new Attribute(Namespace.ENVIRONMENT,"totpRecency"), OTHER=new Attribute(Namespace.RESOURCE,"id");
    private static final Condition RECENT=new Equal(TOTP,new Text("RECENT"));
    private static final Request REQUEST=new Request("1481",SCOPE,SCOPE,ACTION,RESOURCE,true,Map.of(TOTP,new Text("RECENT")),NOW);
    private Grant grant(Condition condition, List<Policy> restrictions) {
        return new Grant("g","s","1481",SCOPE,ACTION,RESOURCE,condition,NOW.minusSeconds(1),SOURCE_UNTIL,
            restrictions==null?null:new SourceAuthorization("activation",SCOPE,ACTION,RESOURCE,restrictions));
    }
    private Policy policy(String id,Effect effect,Condition condition) {return new Policy(id,SCOPE,ACTION,RESOURCE,effect,condition,Set.of());}
    private Instant deadline(List<Grant> grants,List<Policy> policies,List<PlatformConstraint> constraints) {
        return PolicyFactDependencies.constrainDeadline(REQUEST,grants,policies,constraints,Map.of(TOTP,FACT_UNTIL),SOURCE_UNTIL);
    }

    @Test void unrelatedRecentFactorDoesNotIntroduceAnAuthenticationRequirementOrShortenSourceValidity() {
        assertEquals(SOURCE_UNTIL,deadline(List.of(grant(new Constant(true),List.of())),List.of(),List.of()));
        assertEquals(SOURCE_UNTIL,PolicyFactDependencies.constrainDeadline(REQUEST,List.of(grant(RECENT,List.of())),List.of(),List.of(),Map.of(),SOURCE_UNTIL));
    }
    @Test void sourceAndMigratedRestrictionsKeepTheirExplicitFactDeadline() {
        assertEquals(FACT_UNTIL,deadline(List.of(grant(RECENT,List.of())),List.of(),List.of()));
        assertEquals(FACT_UNTIL,deadline(List.of(grant(new Constant(true),List.of(policy("reviewed",Effect.ALLOW,RECENT)))),List.of(),List.of()));
    }
    @Test void publishedPositiveOnlyCountsWhenThePdpUsesItButDeniesAndPlatformConstraintsAlwaysCount() {
        var allow=policy("allow",Effect.ALLOW,RECENT);
        assertEquals(SOURCE_UNTIL,deadline(List.of(grant(new Constant(true),List.of())),List.of(allow),List.of()));
        assertEquals(FACT_UNTIL,deadline(List.of(grant(new Constant(true),null)),List.of(allow),List.of()));
        assertEquals(FACT_UNTIL,deadline(List.of(grant(new Constant(true),List.of())),List.of(policy("deny-expired",Effect.DENY,new Not(RECENT))),List.of()));
        assertEquals(FACT_UNTIL,deadline(List.of(grant(new Constant(true),List.of())),List.of(),List.of(new PlatformConstraint("expired",ACTION,RESOURCE,new Not(RECENT)))));
    }
    @Test void unrelatedSubjectScopeActionResourceAndExpiredGrantsCannotConstrainTheRequest() {
        var foreign=new Scope(ScopeKind.TENANT,"7");
        var grants=List.of(
            new Grant("subject","s","other",SCOPE,ACTION,RESOURCE,RECENT,NOW.minusSeconds(1),SOURCE_UNTIL),
            new Grant("scope","s","1481",foreign,ACTION,RESOURCE,RECENT,NOW.minusSeconds(1),SOURCE_UNTIL),
            new Grant("action","s","1481",SCOPE,"access:role:delete",RESOURCE,RECENT,NOW.minusSeconds(1),SOURCE_UNTIL),
            new Grant("resource","s","1481",SCOPE,ACTION,"other",RECENT,NOW.minusSeconds(1),SOURCE_UNTIL),
            new Grant("expired","s","1481",SCOPE,ACTION,RESOURCE,RECENT,NOW.minusSeconds(2),NOW),
            new Grant("future","s","1481",SCOPE,ACTION,RESOURCE,RECENT,NOW.plusSeconds(1),SOURCE_UNTIL));
        assertEquals(SOURCE_UNTIL,deadline(grants,List.of(new Policy("other",foreign,ACTION,RESOURCE,Effect.DENY,RECENT,Set.of())),List.of(new PlatformConstraint("other","access:role:delete",RESOURCE,RECENT))));
    }
    @Test void everyConditionNodeAndBothAttributeOperandsAreTraversedWithoutConflatingLegacyAndTrustedFacts() {
        var third=new Attribute(Namespace.ENVIRONMENT,"epoch");
        var condition=new All(List.of(new Constant(true),new Equal(TOTP,new Text("RECENT")),
            new Any(List.of(new Same(TOTP,OTHER),new Not(new Compare(third,Comparison.GT,new IntegerValue(1))))),
            new CompareAttributes(OTHER,Comparison.GTE,third)));
        assertEquals(Set.of(TOTP,OTHER,third),PolicyFactDependencies.referenced(List.of(condition)));
        assertTrue(TrustedRiskDependencies.referenced(List.of(condition)).isEmpty());
        assertEquals(Set.of(TrustedRiskAttributes.TOTP),TrustedRiskDependencies.referenced(List.of(new Same(TOTP,TrustedRiskAttributes.TOTP))));
    }
    @Test void theEarliestRelevantDeadlineNeverExtendsOriginalSourceValidity() {
        assertEquals(NOW.plusSeconds(10),PolicyFactDependencies.constrainDeadline(REQUEST,List.of(grant(RECENT,List.of())),List.of(),List.of(),Map.of(TOTP,NOW.plusSeconds(20)),NOW.plusSeconds(10)));
    }
    @Test void explicitPolicyFactsExpireAtTheBusinessBoundaryWhileUnconfiguredRecentFactorsDoNot() {
        for(boolean required:List.of(false,true)) {
            var grants=List.of(grant(required?RECENT:new Constant(true),List.of()));
            var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(ACTION,RESOURCE,Set.of("change"),new AttributeSchema(Map.of(TOTP,AttributeSchema.Type.TEXT)))));
            var bundle=new PolicyBundle(1,List.of(),registry,Set.of(),List.of());
            var until=PolicyFactDependencies.constrainDeadline(REQUEST,grants,bundle,Map.of(TOTP,FACT_UNTIL),SOURCE_UNTIL);
            var snapshot=new PbacExecutionService.Snapshot("1040",REQUEST,grants,bundle,1,NOW,until);
            var clock=new MutableClock();var writes=new AtomicInteger();
            var service=new PbacExecutionService(registry,ignored->snapshot,clock,ignored->clock.now=FACT_UNTIL,Map.of());
            if(required) {
                var rejection=assertThrows(PbacExecutionService.AuthorizationRejected.class,()->service.execute(new PbacExecutionService.Invocation("change","1040"),writes::incrementAndGet));
                assertEquals("AUTHORIZATION_SNAPSHOT_STALE",rejection.decision().reason());assertEquals(0,writes.get());
            } else {assertEquals(Integer.valueOf(1),service.execute(new PbacExecutionService.Invocation("change","1040"),writes::incrementAndGet));}
        }
    }
    private static final class MutableClock extends Clock {
        private Instant now=NOW;
        @Override public ZoneId getZone(){return ZoneOffset.UTC;}
        @Override public Clock withZone(ZoneId zone){return this;}
        @Override public Instant instant(){return now;}
    }
}
