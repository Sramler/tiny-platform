package com.tiny.platform.accesscontrol.domain.pbac;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConfiguredOperationRegistryTest {
    private static final AttributeSchema SCHEMA=new AttributeSchema(Map.of());
    private static OperationRegistry snapshot(String action,String version) {
        return new OperationRegistry(List.of(new OperationRegistry.Operation(action,"test-object",Set.of("object.read","object.list"),SCHEMA)),version);
    }
    @Test void existingExecutableUsesCurrentPersistedMappingWithoutRebuildingCode() {
        var current=new AtomicReference<>(snapshot("test:object:read","1:first"));
        var configured=OperationRegistry.configured(current::get);
        assertEquals("test:object:read",configured.requireExecutionPoint("object.read").action());
        current.set(snapshot("customer:object:view","2:second"));
        assertEquals("customer:object:view",configured.requireExecutionPoint("object.read").action());
        assertEquals("2:second",configured.configurationVersion());
        assertThrows(IllegalArgumentException.class,()->configured.requireAction("test:object:read"));
    }
    @Test void missingConfigurationDoesNotFallBackToExecutableNames() {
        var configured=OperationRegistry.configured(()->{throw new IllegalStateException("No configuration");});
        assertThrows(IllegalStateException.class,()->configured.requireExecutionPoint("object.read"));
    }
    @Test void splittingOneExecutableGroupAcrossPermissionsIsRejected() {
        var split=new OperationRegistry(List.of(new OperationRegistry.Operation("test:object:read","test-object",Set.of("object.read"),SCHEMA),new OperationRegistry.Operation("test:object:list","test-object",Set.of("object.list"),SCHEMA)));
        assertThrows(IllegalArgumentException.class,()->split.requireExecutionPoints(Set.of("object.read","object.list")));
    }
    @Test void moduleContractRequiresExecutableFactsButDoesNotFreezeTheCustomerPermission() {
        var current = new AtomicReference<>(snapshot("test:object:read", "1:first"));
        var configured = OperationRegistry.configured(current::get);
        var module = new ExecutionContract.Module("test-object", List.of(
                new ExecutionContract("test-object", Set.of("object.read", "object.list"), SCHEMA)));
        assertEquals("test:object:read", ExecutionContract.materialize(module, configured).operations().iterator().next().action());
        current.set(snapshot("customer:object:view", "2:second"));
        assertEquals("customer:object:view", ExecutionContract.materialize(module, configured).operations().iterator().next().action());
        current.set(new OperationRegistry(List.of(new OperationRegistry.Operation("customer:object:view",
                "different-object", Set.of("object.read", "object.list"), SCHEMA)), "3:bad-resource"));
        assertThrows(IllegalArgumentException.class, () -> ExecutionContract.materialize(module, configured));
    }
}
