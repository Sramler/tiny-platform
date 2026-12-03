package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.application.pbac.*;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import org.junit.jupiter.api.Test;
import java.time.Instant;import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class NativeTechnicalWorkloadSubjectMetadataTest {
 @Test void allFourteenTechnicalOperationsCompileFiniteWorkloadSubjectsAndRejectMissingOrOtherFacts(){
  var operations=new ArrayList<OperationRegistry.Operation>();operations.addAll(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-export-technical"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());operations.addAll(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("native-demo-generation-cleanup"),com.tiny.platform.testsupport.OperationConfigurationFixture.load()).operations());assertEquals(14,operations.size());var registry=new OperationRegistry(operations);var now=Instant.parse("2026-10-11T00:00:00Z");
  for(var op:operations){boolean export=op.resourceType().equals(("native-export-technical"));var attribute=export?(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")):(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"));String subject=export?"workload:export-worker":"workload:demo-generator";assertEquals(AttributeSchema.Type.TEXT,op.attributeSchema().attributes().get(attribute));var scope=new PolicyModel.Scope(op.action().startsWith("platform:")?PolicyModel.ScopeKind.PLATFORM:PolicyModel.ScopeKind.TENANT,op.action().startsWith("platform:")?"platform":"11");var condition=new PolicyModel.Equal(attribute,new PolicyModel.Text(subject));var policy=new PolicyModel.Policy("finite-technical",scope,op.action(),op.resourceType(),PolicyModel.Effect.ALLOW,condition,Set.of());assertDoesNotThrow(()->new PolicyBundle(1,List.of(policy),registry,Set.of(),List.of()));var grant=new PolicyModel.Grant("grant","registered-workload",subject,scope,op.action(),op.resourceType(),new PolicyModel.Constant(true),now.minusSeconds(30),now.plusSeconds(30));var pdp=new PolicyDecisionPoint();
   var current=new PolicyModel.Request(subject,scope,scope,op.action(),op.resourceType(),true,Map.of(attribute,new PolicyModel.Text(subject)),now);assertEquals(PolicyModel.Outcome.ALLOW,pdp.evaluate(current,List.of(grant),List.of(policy),List.of(),Set.of()).outcome());
   var missing=new PolicyModel.Request(subject,scope,scope,op.action(),op.resourceType(),true,Map.of(),now);assertNotEquals(PolicyModel.Outcome.ALLOW,pdp.evaluate(missing,List.of(grant),List.of(policy),List.of(),Set.of()).outcome());
   var other=new PolicyModel.Request(subject,scope,scope,op.action(),op.resourceType(),true,Map.of(attribute,new PolicyModel.Text("workload:other-worker")),now);assertNotEquals(PolicyModel.Outcome.ALLOW,pdp.evaluate(other,List.of(grant),List.of(policy),List.of(),Set.of()).outcome());
  }
 }
}
