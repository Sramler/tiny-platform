package com.tiny.platform.numbering.server;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandaloneOperationContractsTest {
    @Test void independentHostHasCompletePolicyTypesWithoutInstallingForeignHttpHandlers() {
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        OperationContracts.validate(registry);
        assertEquals(520, OperationContracts.modules().stream().flatMap(m -> m.operations().stream()).mapToInt(c -> c.executionPoints().size()).sum());
        assertEquals(411, registry.operations().size());
        assertNotNull(registry.requireAction("platform:user:create"));
        assertNotNull(registry.requireAction("platform:demo:usage:generate"));
        assertThrows(IllegalArgumentException.class, () -> registry.requireExecutionPoint("uninstalled.unknown"));
    }
}
