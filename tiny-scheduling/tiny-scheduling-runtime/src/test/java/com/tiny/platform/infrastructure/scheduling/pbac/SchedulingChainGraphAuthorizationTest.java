package com.tiny.platform.infrastructure.scheduling.pbac;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import static org.assertj.core.api.Assertions.*;
class SchedulingChainGraphAuthorizationTest {
    private final Instant now=Instant.parse("2026-10-08T00:00:00Z");
    private final PolicyModel.Scope scope=new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"7");
    private final OperationRegistry registry=OperationRegistry.aggregate(List.of(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("scheduling-chain-version"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
    private SchedulingChainGraphAuthorization.Authority authority(Map<String,PolicyModel.Condition> sources){
        var policies=new ArrayList<PolicyModel.Policy>();var grants=new ArrayList<PolicyModel.Grant>();
        for(var operation:registry.operations())policies.add(new PolicyModel.Policy(operation.action(),scope,operation.action(),operation.resourceType(),PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of()));
        sources.forEach((action,condition)->grants.add(new PolicyModel.Grant("grant:"+action,"source:"+action,"1",scope,action,registry.requireAction(action).resourceType(),condition,now.minusSeconds(1),now.plusSeconds(60))));
        return new SchedulingChainGraphAuthorization.Authority(1,scope,false,"UNKNOWN",new PolicyBundle(1,policies,registry,Set.of(),List.of()),grants,now,now.plusSeconds(1));
    }
    private SchedulingChainGraphAuthorization.Version version(){return new SchedulingChainGraphAuthorization.Version("9007199254740993","9","2","1","DRAFT","1",null);}
    private SchedulingChainGraphChanges.Plan nodeChange(){var node=new SchedulingChainGraph.Node("task","TASK","7",null,"Task",null,60,0,null,null,null);return new SchedulingChainGraphChanges.Plan(List.of(new SchedulingChainGraphChanges.NodeChange("create","task",null,node)),List.of());}
    @Test void versionWriteDoesNotGrantChangedNodeAuthority(){var records=new ArrayList<PbacExecutionService.AuditRecord>();var pep=new SchedulingChainGraphAuthorization(registry,Clock.fixed(now,ZoneOffset.UTC),records::add);var current=authority(Map.of("scheduling:chain-version:update",new PolicyModel.Constant(true)));pep.version(current,"update",version(),version());assertThatThrownBy(()->pep.children(current,version(),null,nodeChange())).isInstanceOf(PbacExecutionService.AuthorizationRejected.class);assertThat(records).hasSize(2);assertThat(records.getLast().decision().outcome()).isEqualTo(PolicyModel.Outcome.NOT_APPLICABLE);}
    @Test void eachChangedObjectEvaluatesItsOwnAssociatedSourcePredicate(){var records=new ArrayList<PbacExecutionService.AuditRecord>();var pep=new SchedulingChainGraphAuthorization(registry,Clock.fixed(now,ZoneOffset.UTC),records::add);var current=authority(Map.of("scheduling:chain-version:update",new PolicyModel.Constant(true),"scheduling:chain-node:create",new PolicyModel.Constant(false)));assertThatThrownBy(()->pep.children(current,version(),null,nodeChange())).isInstanceOf(PbacExecutionService.AuthorizationRejected.class);assertThat(records.getFirst().decision().outcome()).isEqualTo(PolicyModel.Outcome.NOT_APPLICABLE);}
    @Test void publishIsIndependentOfVersionUpdate(){var records=new ArrayList<PbacExecutionService.AuditRecord>();var pep=new SchedulingChainGraphAuthorization(registry,Clock.fixed(now,ZoneOffset.UTC),records::add);var current=authority(Map.of("scheduling:chain-version:update",new PolicyModel.Constant(true)));assertThatThrownBy(()->pep.version(current,"publish",version(),version())).isInstanceOf(PbacExecutionService.AuthorizationRejected.class);assertThat(records.getFirst().invocation().resourceId()).isEqualTo("9007199254740993");}
    @Test void expiredSourceLeaseCannotAuthorizeChildWrite(){var pep=new SchedulingChainGraphAuthorization(registry,Clock.fixed(now.plusSeconds(2),ZoneOffset.UTC),ignored->{});var current=authority(Map.of("scheduling:chain-node:create",new PolicyModel.Constant(true)));assertThatThrownBy(()->pep.children(current,version(),null,nodeChange())).isInstanceOf(PbacExecutionService.AuthorizationRejected.class);}
}
