package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConditionalExecutionChecksTest {
    private static final AttributeSchema SCHEMA=new AttributeSchema(Map.of());
    private ExecutionContract entry(){return new ExecutionContract("role",Set.of("change"),SCHEMA).withPrimaryChecks();}
    @Test void branchesRemainSeparateAndUseCurrentConfiguredActions(){
        var contract=entry().withConditionalChecks("change","adding","The parsed delta contains additions",List.of(Set.of("change","grant")))
            .withConditionalChecks("change","removing","The parsed delta contains removals",List.of(Set.of("change","revoke")))
            .withConditionalChecks("change","mixed","The parsed delta contains both",List.of(Set.of("change","grant","revoke")));
        var modules=List.of(new ExecutionContract.Module("roles",List.of(contract,new ExecutionContract("permission",Set.of("grant"),SCHEMA),new ExecutionContract("permission",Set.of("revoke"),SCHEMA))));
        OperationContracts.validateEntryChecks(modules);
        var configured=new OperationRegistry(List.of(new OperationRegistry.Operation("customer:role:change","role",Set.of("change"),SCHEMA),
            new OperationRegistry.Operation("customer:permission:grant","permission",Set.of("grant"),SCHEMA),new OperationRegistry.Operation("customer:permission:revoke","permission",Set.of("revoke"),SCHEMA)));
        assertEquals(List.of(Set.of("customer:role:change")),OperationContracts.entryChecks(modules,"change",configured).orElseThrow());
        var branches=OperationContracts.conditionalChecks(modules,"change",configured);
        assertEquals(Set.of("adding","removing","mixed"),branches.keySet());
        assertEquals(List.of(Set.of("customer:role:change","customer:permission:revoke")),branches.get("removing").alternatives());
        assertFalse(branches.get("removing").alternatives().getFirst().contains("customer:permission:grant"));
        assertEquals(List.of(Set.of("customer:role:change","customer:permission:grant","customer:permission:revoke")),branches.get("mixed").alternatives());
    }
    @Test void unknownEntryOrBranchOmittingUnconditionalChecksIsRejected(){
        assertThrows(IllegalArgumentException.class,()->new ExecutionContract("role",Set.of("change"),SCHEMA).withConditionalChecks("change","adding","Adds a permission",List.of(Set.of("change","grant"))));
        assertThrows(IllegalArgumentException.class,()->entry().withConditionalChecks("change","adding","Adds a permission",List.of(Set.of("grant"))));
        var composite=entry().withEntryChecks("change",List.of(Set.of("change","read")));
        assertThrows(IllegalArgumentException.class,()->composite.withConditionalChecks("change","adding","Adds a permission",List.of(Set.of("change","grant"))));
        var contract=entry().withConditionalChecks("change","adding","Adds a permission",List.of(Set.of("change","unknown")));
        assertThrows(IllegalArgumentException.class,()->OperationContracts.validateEntryChecks(List.of(new ExecutionContract.Module("roles",List.of(contract)))));
    }
    @Test void conditionNamesAndBudgetsAreBoundedAndImmutable(){
        assertThrows(IllegalArgumentException.class,()->entry().withConditionalChecks("change","","Adds a permission",List.of(Set.of("change"))));
        assertThrows(IllegalArgumentException.class,()->entry().withConditionalChecks("change","adding"," ",List.of(Set.of("change"))));
        var contract=entry().withConditionalChecks("change","adding","Adds a permission",List.of(Set.of("change","grant")));
        assertThrows(IllegalArgumentException.class,()->contract.withConditionalChecks("change","adding","Duplicate",List.of(Set.of("change"))));
        assertThrows(UnsupportedOperationException.class,()->contract.conditionalChecks().get("change").clear());
        assertThrows(UnsupportedOperationException.class,()->contract.conditionalChecks().get("change").get("adding").alternatives().getFirst().clear());
    }
}
