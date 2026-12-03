package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;

class WorkloadSameSourceCeilingTest {
    final Instant now=Instant.parse("2026-11-17T00:00:00Z");
    final Scope scope=PolicyPublication.PLATFORM;
    final String action="platform:workload-source:propose";
    final Request request=new Request("1481",scope,scope,action,"workload-source",true,Map.of(),now);
    Grant grant(String id,List<Policy> restrictions) { return new Grant(id,id,"1481",scope,action,"workload-source",new Constant(true),now.minusSeconds(1),now.plusSeconds(60),new SourceAuthorization(id,scope,action,"workload-source",restrictions)); }
    Policy policy(String id,Effect effect,Condition condition){return new Policy(id,scope,action,"workload-source",effect,condition,Set.of());}
    PolicyBundle bundle(List<Policy> policies){var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(action,"workload-source",Set.of("workload-source.propose"),new AttributeSchema(Map.of()))),"1");return new PolicyBundle(1,policies,registry,Set.of(),List.of());}
    @Test void aggregateAllowCannotBorrowCeilingFromSourceWhoseOwnPositiveRestrictionFails() {
        var a=grant("source-a",List.of());
        var b=grant("source-b",List.of(policy("b-only",Effect.ALLOW,new Constant(false))));
        var aggregate=new PolicyDecisionPoint().evaluate(request,List.of(a,b),List.of(),List.of(),Set.of());
        assertEquals(Outcome.ALLOW,aggregate.outcome());assertTrue(aggregate.grantIds().contains(b.id()),"matched id alone is insufficient");
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireCeiling(aggregate,b,GrantAuthorityLimits.unrestricted(),action,"business:item:edit","item",new Constant(true),Map.of(),false));
        var own=JdbcWorkloadSourceGovernanceService.sourceDecision(request,b,bundle(List.of()),now.plusSeconds(60));
        assertNotEquals(Outcome.ALLOW,own.outcome());
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireCeiling(own,b,GrantAuthorityLimits.unrestricted(),action,"business:item:edit","item",new Constant(true),Map.of(),false));
        assertEquals(Outcome.ALLOW,JdbcWorkloadSourceGovernanceService.sourceDecision(request,a,bundle(List.of()),now.plusSeconds(60)).outcome());
    }
    @Test void currentExplicitDenyStillBlocksAnIndividuallyAllowingSource() {
        var decision=JdbcWorkloadSourceGovernanceService.sourceDecision(request,grant("source",List.of()),bundle(List.of(policy("deny",Effect.DENY,new Constant(true)))),now.plusSeconds(60));
        assertEquals(Outcome.DENY,decision.outcome());assertEquals("EXPLICIT_DENY",decision.reason());
    }
    @Test void independentSourceDecisionUsesBoundTrustedRiskAndItsDeadlineGuard() {
        var riskAttribute=TrustedRiskAttributes.TOTP;
        var restricted=grant("source",List.of(policy("risk",Effect.ALLOW,new Equal(riskAttribute,new Text("RECENT")))));
        assertNotEquals(Outcome.ALLOW,JdbcWorkloadSourceGovernanceService.sourceDecision(request,restricted,bundle(List.of()),now.plusSeconds(60)).outcome());
        var risk=mock(TrustedRiskFactsPort.class);var subject=new TrustedRiskFactsPort.SubjectBinding("1481",scope);
        var captured=new TrustedRiskFactsPort.Capture(subject,"native-original-authentication","a".repeat(64),"b".repeat(64),now,now.plusSeconds(10),Map.of(riskAttribute,new Text("RECENT")),Map.of());
        when(risk.supports(subject)).thenReturn(true);when(risk.capture(subject)).thenReturn(captured);
        try(var binding=TrustedRiskFactsPip.bind(risk)) {
            assertEquals(Outcome.ALLOW,JdbcWorkloadSourceGovernanceService.sourceDecision(request,restricted,bundle(List.of()),now.plusSeconds(60)).outcome());
        }
        verify(risk).guardPhase(captured,now.plusSeconds(10));
    }
}
