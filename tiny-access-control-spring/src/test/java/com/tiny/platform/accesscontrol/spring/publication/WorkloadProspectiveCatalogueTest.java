package com.tiny.platform.accesscontrol.spring.publication;

import com.tiny.platform.accesscontrol.adapter.web.api.WorkloadSourceUseCase.CatalogueScope;
import com.tiny.platform.accesscontrol.application.pbac.WorkloadSourceGovernance;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkloadProspectiveCatalogueTest {
    final Instant now=Instant.parse("2026-11-17T00:00:00Z");
    final Scope platform=new Scope(ScopeKind.PLATFORM,"platform");
    final String action="platform:workload-source:read";
    static Attribute resource(String name){return new Attribute(Namespace.RESOURCE,name);}
    Condition scoped(String principal,String type,String id){return new All(List.of(
        new Equal(resource("principalId"),new Text(principal)),
        new Equal(resource("targetScopeType"),new Text(type)),
        new Equal(resource("targetScopeId"),new Text(id))));}
    Decision decide(String principal,CatalogueScope requested,Condition condition,List<Policy> policies){
        var target=JdbcWorkloadSourceGovernanceService.prospectiveTarget(principal,requested);
        var facts=new HashMap<>(target.facts());facts.put(new Attribute(Namespace.SUBJECT,"id"),new Text("11"));
        var request=new Request("11",platform,platform,action,WorkloadSourceGovernance.RESOURCE,true,facts,now);
        var grant=new Grant("read-source","read-assignment","11",platform,action,WorkloadSourceGovernance.RESOURCE,
            condition,now.minusSeconds(1),now.plusSeconds(60),new SourceAuthorization("read-proof",platform,action,WorkloadSourceGovernance.RESOURCE,List.of()));
        return new PolicyDecisionPoint().evaluate(request,List.of(grant),policies,List.of(),Set.of());
    }
    @Test void prospectiveCatalogueCarriesOnlyKnownPrincipalAndExplicitScope(){
        var target=JdbcWorkloadSourceGovernanceService.prospectiveTarget("demo-generator",new CatalogueScope("PLATFORM",null));
        assertEquals(Set.of(resource("principalId"),resource("targetScopeType"),resource("targetScopeId")),target.facts().keySet());
        assertEquals(new Text("platform"),target.facts().get(resource("targetScopeId")));
        assertEquals("workload:demo-generator",target.auditId());assertNull(target.grant());
        for(String unknown:List.of("id","generation","targetAction","targetResourceType"))assertFalse(target.facts().containsKey(resource(unknown)));
    }
    @Test void explicitScopeUsesCurrentReadGrantAndRejectsOtherScopeAndPrincipal(){
        var condition=scoped("demo-generator","TENANT","7");
        assertEquals(Outcome.ALLOW,decide("demo-generator",new CatalogueScope("TENANT",7L),condition,List.of()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("demo-generator",new CatalogueScope("TENANT",8L),condition,List.of()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("demo-generator",new CatalogueScope("PLATFORM",null),condition,List.of()).outcome());
        assertNotEquals(Outcome.ALLOW,decide("another-worker",new CatalogueScope("TENANT",7L),condition,List.of()).outcome());
    }
    @Test void missingSourceFactsCannotSatisfyExistingSourceConditionsEvenUnderNegation(){
        for(Condition condition:List.of(new Equal(resource("id"),new Text("old-source")),
                new Not(new Equal(resource("id"),new Text("old-source"))),
                new Equal(resource("generation"),new IntegerValue(1))))
            assertNotEquals(Outcome.ALLOW,decide("demo-generator",new CatalogueScope("PLATFORM",null),condition,List.of()).outcome());
    }
    @Test void explicitDenyRemainsEffectiveForAnOtherwiseReadableProspectivePrincipal(){
        var condition=scoped("demo-generator","PLATFORM","platform");
        var deny=new Policy("deny",platform,action,WorkloadSourceGovernance.RESOURCE,Effect.DENY,condition,Set.of());
        assertEquals(Outcome.DENY,decide("demo-generator",new CatalogueScope("PLATFORM",null),condition,List.of(deny)).outcome());
    }
    @Test void catalogueRequiresCanonicalScopeInsteadOfInferringOne(){
        assertThrows(IllegalArgumentException.class,()->new CatalogueScope(null,null));
        assertThrows(IllegalArgumentException.class,()->new CatalogueScope("platform",null));
        assertThrows(IllegalArgumentException.class,()->new CatalogueScope("PLATFORM",7L));
        assertThrows(IllegalArgumentException.class,()->new CatalogueScope("TENANT",null));
        assertThrows(IllegalArgumentException.class,()->new CatalogueScope("TENANT",0L));
        assertThrows(IllegalArgumentException.class,()->new CatalogueScope("TENANT",-1L));
    }
}
