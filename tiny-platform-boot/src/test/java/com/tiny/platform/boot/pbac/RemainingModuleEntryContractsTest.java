package com.tiny.platform.boot.pbac;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.authorization.contracts.*;
import java.util.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;
class RemainingModuleEntryContractsTest {
    private final OperationRegistry registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
    private Set<String> actions(String... points){var result=new HashSet<String>();for(String point:points)result.add(registry.requireExecutionPoint(point).action());return result;}
    @ParameterizedTest @ValueSource(strings={"platform","tenant"})
    void demoConditionalListNeverMakesReadAndEditInterchangeable(String scope){
        var modules=new ExportOperationContracts().modules();String base="demo.usage.native."+scope+".",point=base+"list";
        assertEquals(List.of(actions(point)),OperationContracts.entryChecks(modules,point,registry).orElseThrow());
        var variants=OperationContracts.conditionalChecks(modules,point,registry);
        assertEquals(List.of(actions(point,base+"read")),variants.get("view").alternatives());
        assertEquals(List.of(actions(point,base+"update")),variants.get("edit").alternatives());
        for(String stage:List.of("prepare","commit")){
            assertEquals(List.of(actions(base+"clear."+stage,base+"delete")),OperationContracts.entryChecks(modules,base+"clear."+stage,registry).orElseThrow());
            assertEquals(List.of(actions(base+"generate."+stage,base+"create")),OperationContracts.entryChecks(modules,base+"generate."+stage,registry).orElseThrow());
        }
    }
    @ParameterizedTest @ValueSource(strings={"platform","tenant"})
    void exportRetainsFieldAndExecutionChecksWithIndependentApplicableBranches(String scope){
        var modules=new ExportOperationContracts().modules();String base="export.native."+scope+".";
        for(String stage:List.of("prepare","commit")){
            String entry=base+"submit."+stage;var expected=actions(entry,base+"execute",base+"publish",base+"field");
            assertEquals(List.of(expected),OperationContracts.entryChecks(modules,entry,registry).orElseThrow());
            var variants=OperationContracts.conditionalChecks(modules,entry,registry);assertEquals(Set.of("synchronous-download","user-dataset","usage-dataset"),variants.keySet());
            for(var value:variants.values())assertTrue(value.alternatives().getFirst().containsAll(expected));
        }
        assertEquals(List.of(actions(base+"download",base+"field")),OperationContracts.entryChecks(modules,base+"download",registry).orElseThrow());
        assertFalse(OperationContracts.conditionalChecks(modules,base+"download",registry).containsKey("synchronous-download"));
    }
    @ParameterizedTest @ValueSource(strings={"create","update"})
    void organizationParentReadIsConditionalAndCannotBeInferredAsAnAutomaticGrant(String verb){
        var modules=new WorkforceOperationContracts().modules();String entry="workforce.organization.command."+verb;
        assertEquals(List.of(actions(entry)),OperationContracts.entryChecks(modules,entry,registry).orElseThrow());
        assertEquals(List.of(actions(entry,"workforce.organization.command.read")),OperationContracts.conditionalChecks(modules,entry,registry).get("parent-read").alternatives());
    }
}
