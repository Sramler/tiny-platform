package com.tiny.platform.accesscontrol.application.pbac;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class WorkloadSourceGovernanceTest {
    private final Instant now=Instant.parse("2026-11-16T00:00:00Z");
    @Test void independentCurrentApprovalAccepted(){
        assertDoesNotThrow(()->WorkloadSourceGovernance.requireApproval("1481","3289",3,3,19,19,now.plusSeconds(1),now));
    }
    @Test void sameActorCannotApprove(){
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireApproval("1481","1481",3,3,19,19,now.plusSeconds(1),now));
    }
    @Test void headReplacementCannotBeAdopted(){
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireApproval("1481","3289",3,4,19,19,now.plusSeconds(1),now));
    }
    @Test void policyChangeRequiresNewProposal(){
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireApproval("1481","3289",3,3,19,20,now.plusSeconds(1),now));
    }
    @Test void exactExpiryRejects(){
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireApproval("1481","3289",3,3,19,19,now,now));
    }
    @Test void contractsContainNoPermissionCodeDefaults(){
        assertEquals(4,WorkloadSourceGovernance.OPERATIONS.operations().size());
        assertEquals(java.util.Set.of("workload-source.read","workload-source.propose","workload-source.approve","workload-source.revoke"),WorkloadSourceGovernance.POINTS);
    }

    @Test void unrelatedAllowedSourceCannotSupplyCeiling(){
        var scope=PolicyPublication.PLATFORM;String action="platform:workload-source:propose";
        var condition=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Equal(
            new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Attribute(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Namespace.RESOURCE,"id"),
            new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Text("only-this"));
        var auth=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.SourceAuthorization("receipt",scope,action,"workload-source",java.util.List.of());
        var source=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Grant("source-a","assignment-a","1481",scope,action,"workload-source",condition,now.minusSeconds(1),now.plusSeconds(60),auth);
        var decision=new com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision(com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.ALLOW,"allowed",java.util.Set.of("source-b"),java.util.Set.of(),java.util.Set.of());
        assertThrows(SecurityException.class,()->WorkloadSourceGovernance.requireCeiling(decision,source,com.tiny.platform.accesscontrol.domain.pbac.GrantAuthorityLimits.unrestricted(),action,"demo:data:edit","demo-data",condition,java.util.Map.of(),false));
    }
}
