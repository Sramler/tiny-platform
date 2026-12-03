package com.tiny.platform.infrastructure.auth.user.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.identityaccess.application.port.NativeIdentityCommands;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeIdentityEditPresentationTest {
    private static final PolicyModel.Scope SCOPE=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
    private static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    private static NativeIdentityCommands.GlobalView target(String id,boolean builtin,boolean deleted){return new NativeIdentityCommands.GlobalView(id,"1",new NativeIdentityCommands.Definition("test","TEST",true,true,true,true),builtin,deleted);}
    @Test void ordinaryAccountCanPresentEditingButBuiltinUsernameRemainsImmutable(){
        var normal=JdbcNativeGlobalIdentities.editPresentation(target("12",false,false),NavigationDependencyProjection.State.PRESENT);
        assertEquals("AVAILABLE",normal.state());assertTrue(normal.editableFields().contains("username"));assertFalse(normal.editableFields().contains("userCode"));
        var builtin=JdbcNativeGlobalIdentities.editPresentation(target("12",true,false),NavigationDependencyProjection.State.PRESENT);
        assertFalse(builtin.editableFields().contains("username"));assertTrue(builtin.editableFields().contains("enabled"),"Builtin status governance remains policy-controlled");
    }
    @Test void deniedMissingOrDeletedCannotPresentWritableFields(){
        for(var state:List.of(NavigationDependencyProjection.State.NO_SOURCE,NavigationDependencyProjection.State.POLICY_DENIED))
            assertEquals(NativeIdentityCommands.EditPresentation.unavailable(),JdbcNativeGlobalIdentities.editPresentation(target("12",false,false),state));
        assertEquals(NativeIdentityCommands.EditPresentation.unavailable(),JdbcNativeGlobalIdentities.editPresentation(target("12",false,true),NavigationDependencyProjection.State.PRESENT));
    }
    @Test void exactOwnerAndBuiltinFactsSuppressOrdinaryAccountGovernance(){
        for(var value:List.of(target("12",false,false),target("7",false,false),target("12",true,false))){
            var facts=JdbcNativeGlobalIdentities.presentationFacts(value,7);
            var condition=new PolicyModel.All(List.of(new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"ownedBySubject")),new PolicyModel.Flag(false)),new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"targetBuiltin")),new PolicyModel.Flag(false))));
            var state=project(value,condition,facts);
            assertEquals(value.builtin()||value.userId().equals("7")?NavigationDependencyProjection.State.NO_SOURCE:NavigationDependencyProjection.State.PRESENT,state);
            assertFalse(facts.containsKey((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256"))),"Do not pretend a not-yet-entered definition is authorized");
        }
    }
    @Test void proposedFactsRemainConditionalRatherThanPretendingAnOperationIsAllowed(){
        var value=target("12",false,false);var condition=new PolicyModel.Equal((new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"proposedDefinitionSha256")),new PolicyModel.Text("future-definition"));
        var state=project(value,condition,JdbcNativeGlobalIdentities.presentationFacts(value,7));assertEquals(NavigationDependencyProjection.State.CONDITIONAL,state);
        assertEquals("CONDITIONAL",JdbcNativeGlobalIdentities.editPresentation(value,state).state());
    }
    private NavigationDependencyProjection.State project(NativeIdentityCommands.GlobalView target,PolicyModel.Condition condition,Map<PolicyModel.Attribute,PolicyModel.Value>facts){
        var grant=new PolicyModel.Grant("g","s","7",SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),condition,NOW.minusSeconds(1),NOW.plusSeconds(60),new PolicyModel.SourceAuthorization("proof",SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),List.of()));
        var request=new PolicyModel.Request("7",SCOPE,SCOPE,((com.tiny.platform.testsupport.OperationConfigurationFixture.load()).requireExecutionPoints(Set.of("identity.global.update")).action()),("native-identity"),true,facts,NOW);
        return new NavigationDependencyProjection().assess(request,List.of(grant),List.of(),List.of());
    }
}
