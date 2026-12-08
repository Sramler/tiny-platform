package com.tiny.platform.numbering.server;

import com.tiny.platform.accesscontrol.domain.pbac.*;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StandaloneOperationContractsTest {
    @Test void independentHostHasCompletePolicyTypesWithoutInstallingForeignHttpHandlers() {
        var registry = com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        OperationContracts.validate(registry);
        var configuredPoints = registry.operations().stream().flatMap(op -> op.executionPoints().stream())
            .collect(Collectors.toSet());
        var installedPoints = OperationContracts.modules().stream().flatMap(module -> module.operations().stream())
            .flatMap(contract -> contract.executionPoints().stream()).collect(Collectors.toSet());
        assertEquals(configuredPoints, installedPoints, "Standalone numbering must install every configured execution point");
        assertNotNull(registry.requireAction("platform:user:create"));
        assertNotNull(registry.requireAction("platform:demo:usage:generate"));
        assertThrows(IllegalArgumentException.class, () -> registry.requireExecutionPoint("uninstalled.unknown"));
    }
}
