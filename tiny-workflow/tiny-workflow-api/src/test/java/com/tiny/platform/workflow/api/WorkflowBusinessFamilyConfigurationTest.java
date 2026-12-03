package com.tiny.platform.workflow.api;

import com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema;
import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowBusinessFamilyConfigurationTest {
    private OperationRegistry.Operation operation(String key, String phase, String action) {
        return new OperationRegistry.Operation(action, "workflow-business-request", Set.of("workflow-business." + key + "." + phase), new AttributeSchema(Map.of()));
    }
    private OperationRegistry complete(String key, String prefix) {
        return new OperationRegistry(List.of(operation(key,"start",prefix+":start"), operation(key,"approve",prefix+":approve"), operation(key,"manage",prefix+":manage")));
    }
    @Test void resolvesConfiguredFamilyWithoutJavaProcessKeyAllowlist() {
        var registry=complete("customer_process", "customer:workflow");
        var family=WorkflowBusinessDomainCommands.family(registry,"customer_process").orElseThrow();
        assertEquals("customer:workflow:start",family.start(registry));
        assertEquals("customer:workflow:approve",family.approve(registry));
        assertEquals("customer:workflow:manage",family.manage(registry));
        assertTrue(WorkflowBusinessDomainCommands.family(registry,"unknown").isEmpty());
    }
    @Test void partialFamilyCannotMasqueradeAsSupportedBusinessProcess() {
        var registry=new OperationRegistry(List.of(operation("customer_process","start","customer:workflow:start")));
        assertThrows(IllegalArgumentException.class,()->WorkflowBusinessDomainCommands.family(registry,"customer_process"));
    }
    @Test void rechecksCurrentConfigurationAndDoesNotCacheOldPermissionMapping() {
        var current=new AtomicReference<>(complete("customer_process","customer:workflow"));
        var live=OperationRegistry.configured(current::get);
        var family=WorkflowBusinessDomainCommands.family(live,"customer_process").orElseThrow();
        current.set(complete("customer_process","customer:changed"));
        assertEquals("customer:changed:approve",family.approve(live));
        current.set(complete("different_process","customer:other"));
        assertTrue(WorkflowBusinessDomainCommands.family(live,"customer_process").isEmpty());
        assertThrows(IllegalArgumentException.class,()->family.approve(live));
    }
}
