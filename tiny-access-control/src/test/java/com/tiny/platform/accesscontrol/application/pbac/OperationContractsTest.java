package com.tiny.platform.accesscontrol.application.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.net.URL;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class OperationContractsTest {
    @TempDir Path services;
    static final PolicyModel.Attribute ID = new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE, "id");
    static final ExecutionContract READ = operation("test:contract:read", "test.contract.read");
    static ExecutionContract operation(String action, String point) {
        return new ExecutionContract("test-contract", Set.of(point),
                new AttributeSchema(Map.of(ID, AttributeSchema.Type.TEXT)));
    }
    public static class First implements ExecutionContractProvider {
        public Collection<ExecutionContract.Module> modules() { return List.of(new ExecutionContract.Module("first", List.of(READ))); }
    }
    public static class DuplicateModule implements ExecutionContractProvider {
        public Collection<ExecutionContract.Module> modules() { return List.of(new ExecutionContract.Module("first", List.of(operation("test:contract:write", "test.contract.write")))); }
    }
    public static class DuplicateAction implements ExecutionContractProvider {
        public Collection<ExecutionContract.Module> modules() { return List.of(new ExecutionContract.Module("second", List.of(READ))); }
    }
    public static class DuplicatePoint implements ExecutionContractProvider {
        public Collection<ExecutionContract.Module> modules() { return List.of(new ExecutionContract.Module("second", List.of(operation("test:contract:write", "test.contract.read")))); }
    }
    private ClassLoader loader(Class<?>... providers) throws Exception {
        Path descriptor = services.resolve("providers-" + UUID.randomUUID());
        Files.write(descriptor, Arrays.stream(providers).map(Class::getName).toList());
        URL url = descriptor.toUri().toURL();
        return new ClassLoader(getClass().getClassLoader()) {
            @Override public Enumeration<URL> getResources(String name) throws java.io.IOException {
                if (name.equals("META-INF/services/" + ExecutionContractProvider.class.getName()))
                    return Collections.enumeration(providers.length == 0 ? List.of() : List.of(url));
                return super.getResources(name);
            }
        };
    }
    @Test void missingInstalledProviderFailsClosed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> OperationContracts.modules(loader()));
    }
    @Test void installedContractPreservesActionsPointsAndAttributeTypes() throws Exception {
        var registry = OperationContracts.modules(loader(First.class));
        assertEquals(READ, registry.getFirst().operations().iterator().next());
        assertEquals(AttributeSchema.Type.TEXT, READ.attributeSchema().attributes().get(ID));
    }
    @Test void duplicateModuleFailsClosed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> OperationContracts.modules(loader(First.class, DuplicateModule.class)));
    }
    @Test void identicalActionIsStillDuplicateAndFailsClosed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> OperationContracts.modules(loader(First.class, DuplicateAction.class)));
    }
    @Test void ambiguousExecutionPointFailsClosed() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> OperationContracts.modules(loader(First.class, DuplicatePoint.class)));
    }
}
