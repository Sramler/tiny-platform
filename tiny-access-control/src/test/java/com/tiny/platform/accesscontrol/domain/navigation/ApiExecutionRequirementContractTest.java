package com.tiny.platform.accesscontrol.domain.navigation;

import com.tiny.platform.accesscontrol.domain.navigation.ApiDependencyRules.ActionRequirement;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ApiExecutionRequirementContractTest {
    private static final String EDIT="customer:record:edit",READ="customer:record:read",LIST="customer:record:list";
    private static ActionRequirement atom(int group,String action,boolean negated){return new ActionRequirement(group,action,negated);}
    @Test void primaryEntryDoesNotInventAnExtraReadGrant() {
        var actual=List.of(Set.of(EDIT));
        assertTrue(ApiDependencyRules.matchesExecutionChecks(EDIT,actual,List.of()));
        assertTrue(ApiDependencyRules.matchesExecutionChecks(EDIT,actual,List.of(atom(0,EDIT,false))));
        assertFalse(ApiDependencyRules.matchesExecutionChecks(EDIT,actual,List.of(atom(0,EDIT,false),atom(0,READ,false))));
    }
    @Test void realCompositeAlternativesCannotBeOmittedOrConvertedToAllOf() {
        var actual=List.of(Set.of(EDIT,READ),Set.of(EDIT,LIST));
        var valid=List.of(atom(0,EDIT,false),atom(0,READ,false),atom(1,EDIT,false),atom(1,LIST,false));
        assertTrue(ApiDependencyRules.matchesExecutionChecks(EDIT,actual,valid));
        assertFalse(ApiDependencyRules.matchesExecutionChecks(EDIT,actual,List.of(atom(0,EDIT,false))));
        assertFalse(ApiDependencyRules.matchesExecutionChecks(EDIT,actual,List.of(atom(0,READ,false),atom(0,LIST,false))));
    }
    @Test void sharedCommandsAreCheckedPerBranchNotAsAPermissionUnion() {
        var alternatives=List.of(atom(0,EDIT,false),atom(1,READ,false),atom(2,LIST,false));
        for(String selected:List.of(EDIT,READ,LIST))assertTrue(ApiDependencyRules.matchesExecutionChecks(selected,List.of(Set.of(selected)),alternatives));
        assertFalse(ApiDependencyRules.matchesExecutionChecks(READ,List.of(Set.of(READ)),List.of(atom(0,EDIT,false))));
    }
    @Test void negationIsPreservedAndComparedLogicallyRatherThanDropped() {
        assertFalse(ApiDependencyRules.matchesExecutionChecks(EDIT,List.of(Set.of(EDIT)),List.of(atom(0,READ,true))));
        assertTrue(ApiDependencyRules.matchesExecutionChecks(EDIT,List.of(Set.of(EDIT)),List.of(atom(0,READ,true),atom(1,READ,false))));
        assertFalse(ApiDependencyRules.matchesExecutionChecks(EDIT,List.of(Set.of(EDIT)),List.of(atom(0,EDIT,true))));
    }
    @Test void anUnknownEntryIsDistinctFromReviewedPrimaryAndUsesCustomerConfiguration() {
        var schema=new AttributeSchema(Map.of());
        var declared=new ExecutionContract("record",Set.of("record.save","record.edit-read"),schema).withPrimaryChecks("record.edit-read");
        var modules=List.of(new ExecutionContract.Module("record",List.of(declared)));
        var registry=new OperationRegistry(List.of(new OperationRegistry.Operation(EDIT,"record",declared.executionPoints(),schema)));
        assertTrue(OperationContracts.entryChecks(modules,"record.save",registry).isEmpty());
        assertEquals(List.of(Set.of(EDIT)),OperationContracts.entryChecks(modules,"record.edit-read",registry).orElseThrow());
        var renamed=new OperationRegistry(List.of(new OperationRegistry.Operation("customer:record:modify","record",declared.executionPoints(),schema)));
        assertEquals(List.of(Set.of("customer:record:modify")),OperationContracts.entryChecks(modules,"record.edit-read",renamed).orElseThrow());
    }
    @Test void contractCannotInventAnUnknownPointOrOmitItsOwnDecision() {
        var schema=new AttributeSchema(Map.of());var entry=new ExecutionContract("record",Set.of("record.save"),schema);
        assertThrows(IllegalArgumentException.class,()->entry.withEntryChecks("record.save",List.of(Set.of("record.read"))));
        assertThrows(IllegalArgumentException.class,()->entry.withPrimaryChecks("record.other"));
        var missing=entry.withEntryChecks("record.save",List.of(Set.of("record.save","record.read")));
        assertThrows(IllegalArgumentException.class,()->OperationContracts.validateEntryChecks(List.of(new ExecutionContract.Module("record",List.of(missing)))));
    }
    @Test void comparisonHasAnExplicitInputBudget() {
        var oversized=java.util.stream.IntStream.range(0,65).mapToObj(i->atom(0,"customer:item"+i+":read",false)).toList();
        assertThrows(IllegalArgumentException.class,()->ApiDependencyRules.matchesExecutionChecks(EDIT,List.of(Set.of(EDIT)),oversized));
        assertThrows(IllegalArgumentException.class,()->ApiDependencyRules.matchesExecutionChecks(EDIT,List.of(),List.of()));
    }
}
