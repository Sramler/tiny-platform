package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConfigurationChangesTest {
    private static final String DIGEST="a".repeat(64);
    private final ConfigurationChanges.Definition definition=new ConfigurationChanges.Definition("test:configured:read","record",List.of(new ConfigurationChanges.AttributeDefinition(PolicyModel.Namespace.RESOURCE,"id",AttributeSchema.Type.TEXT)),true);
    @Test void completeConfigurationBuildsOnlyExplicitDefinitionsAndBindings(){
        var change=new ConfigurationChanges.OperationChange(1,DIGEST,List.of(definition),List.of(new ConfigurationChanges.Binding("test.record.read",definition.action())));
        assertEquals(definition.action(),change.registry().requireExecutionPoint("test.record.read").action());
        assertEquals(AttributeSchema.Type.TEXT,change.registry().requireAction(definition.action()).attributeSchema().attributes().get(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")));
    }
    @Test void missingDefinitionDuplicatePointAndDuplicateAttributeFail(){
        assertThrows(IllegalArgumentException.class,()->new ConfigurationChanges.OperationChange(1,DIGEST,List.of(definition),List.of(new ConfigurationChanges.Binding("test.record.read","test:unknown:read"))).registry());
        var binding=new ConfigurationChanges.Binding("test.record.read",definition.action());
        assertThrows(IllegalArgumentException.class,()->new ConfigurationChanges.OperationChange(1,DIGEST,List.of(definition),List.of(binding,binding)).registry());
        var a=definition.attributes().getFirst();
        assertThrows(IllegalArgumentException.class,()->new ConfigurationChanges.Definition(definition.action(),"record",List.of(a,a),true).schema());
    }
    @Test void baselineReplacementRequiresMatchingConfiguredResourceAndTypedCondition(){
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(definition.action(),"record",Set.of("test.record.read"),definition.schema())));
        var wrong=new ConfigurationChanges.BaselineChange("SELF_SERVICE","PLATFORM",1,DIGEST,true,List.of(new ConfigurationChanges.BaselineRule(definition.action(),"other",new PolicyModel.Constant(true))));
        assertThrows(IllegalArgumentException.class,()->new ConfigurationChanges(List.of(),List.of(wrong)).candidateRegistry(registry));
        var unknown=new ConfigurationChanges.BaselineChange("SELF_SERVICE","PLATFORM",1,DIGEST,true,List.of(new ConfigurationChanges.BaselineRule(definition.action(),"record",new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"unknown"),new PolicyModel.Text("x")))));
        assertThrows(IllegalArgumentException.class,()->new ConfigurationChanges(List.of(),List.of(unknown)).candidateRegistry(registry));
    }
    @Test void publishedExecutionUsesCurrentRegistryInsteadOfReplayingEmbeddedConfiguration(){
        var old=new OperationRegistry(List.of(new OperationRegistry.Operation("test:old:read","record",Set.of("test.record.read"),definition.schema())));
        var change=new ConfigurationChanges.OperationChange(1,DIGEST,List.of(definition),List.of(new ConfigurationChanges.Binding("test.record.read",definition.action())));
        var policy=new PolicyModel.Policy("configured",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),definition.action(),"record",PolicyModel.Effect.ALLOW,new PolicyModel.Constant(true),Set.of());
        var release=new PolicyRelease(2,List.of(policy),List.of(),new ConfigurationChanges(List.of(change),List.of()));
        assertDoesNotThrow(()->release.compileCandidate(old,Set.of()));
        assertThrows(IllegalArgumentException.class,()->release.compile(old,Set.of()));
        assertDoesNotThrow(()->release.compile(change.registry(),Set.of()));
    }
    @Test void symbolicBaselineContainmentPreservesOwnershipWithoutBindingOneParticularActor(){
        var owner=new PolicyModel.Same(new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id"),new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"userId"));
        var extra=new PolicyModel.Equal(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"present"),new PolicyModel.Flag(true));
        assertTrue(GrantConditionContainment.conditionContained(owner,owner));
        assertTrue(GrantConditionContainment.conditionContained(new PolicyModel.All(List.of(owner,extra)),owner));
        assertFalse(GrantConditionContainment.conditionContained(new PolicyModel.Constant(true),owner));
        assertFalse(GrantConditionContainment.conditionContained(new PolicyModel.Any(List.of(owner,new PolicyModel.Constant(true))),owner));
    }
}
