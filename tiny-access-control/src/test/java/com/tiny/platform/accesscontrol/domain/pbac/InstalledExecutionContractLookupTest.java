package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Retiring Metadata must retain the complete installed executable boundary, not just a matching point. */
class InstalledExecutionContractLookupTest {
    private ExecutionContract menuRead() {
        return OperationContracts.requireExecutionPoint("menu.carrier.list");
    }
    private OperationRegistry configured(ExecutionContract contract, String resource, AttributeSchema schema) {
        return new OperationRegistry(List.of(new OperationRegistry.Operation("customer:menu:view", resource,
            contract.executionPoints(), schema)));
    }
    @Test void pointLookupReturnsEntireMultiPointGroupAndInstalledTypes() {
        var contract=menuRead();
        assertTrue(contract.executionPoints().size()>1);
        assertTrue(contract.executionPoints().containsAll(Set.of("menu.carrier.list","menu.carrier.parent","menu.carrier.tree-all")));
        assertEquals("menu",contract.resourceType());
        assertEquals(contract,OperationContracts.requireExecutionPoint("menu.carrier.parent"));
        var selected=OperationContracts.forExecutionPoints(contract.executionPoints());
        assertEquals(List.of(contract),List.copyOf(selected.operations()));
        var materialized=ExecutionContract.materialize(selected,configured(contract,contract.resourceType(),contract.attributeSchema()));
        assertEquals("customer:menu:view",materialized.requireExecutionPoint("menu.carrier.list").action());
    }
    @Test void subsetAndUnknownPointsCannotInventPartialImplementationGroup() {
        assertThrows(IllegalArgumentException.class,()->OperationContracts.forExecutionPoints(Set.of("menu.carrier.list")));
        assertThrows(IllegalArgumentException.class,()->OperationContracts.requireExecutionPoint("unknown.customer.endpoint"));
        assertThrows(IllegalArgumentException.class,()->OperationContracts.forExecutionPoints(Set.of("unknown.customer.endpoint")));
        var augmented=new HashSet<>(menuRead().executionPoints());augmented.add("unknown.customer.endpoint");
        assertThrows(IllegalArgumentException.class,()->OperationContracts.forExecutionPoints(augmented));
    }
    @Test void completeGroupCannotChangeObjectTypeOrTrustedFactTypes() {
        var contract=menuRead();var group=OperationContracts.forExecutionPoints(contract.executionPoints());
        assertThrows(IllegalArgumentException.class,()->ExecutionContract.materialize(group,configured(contract,"other-object",contract.attributeSchema())));
        var changed=new HashMap<>(contract.attributeSchema().attributes());
        var subjectId=new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id");
        assertEquals(AttributeSchema.Type.TEXT,changed.get(subjectId));
        changed.put(subjectId,AttributeSchema.Type.INTEGER);
        assertThrows(IllegalArgumentException.class,()->ExecutionContract.materialize(group,configured(contract,contract.resourceType(),new AttributeSchema(changed))));
    }
    @Test void completeGroupStillRejectsSplitPermissionConfiguration() {
        var contract=menuRead();var points=contract.executionPoints().stream().sorted().toList();
        var first=points.getFirst();var remaining=new HashSet<>(points);remaining.remove(first);
        var split=new OperationRegistry(List.of(
            new OperationRegistry.Operation("customer:menu:first",contract.resourceType(),Set.of(first),contract.attributeSchema()),
            new OperationRegistry.Operation("customer:menu:remaining",contract.resourceType(),remaining,contract.attributeSchema())));
        assertThrows(IllegalArgumentException.class,()->ExecutionContract.materialize(OperationContracts.forExecutionPoints(contract.executionPoints()),split));
    }
}
