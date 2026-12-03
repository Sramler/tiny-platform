package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.*;
import com.tiny.platform.accesscontrol.domain.model.ResourceIdentifier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResourceIdentifierTest {
    @Test void acceptsCanonicalIdentifiersAndRejectsOtherNamespaces() {
        for (String value : java.util.List.of("menu", "dict-item-create", "1-resource", "a".repeat(100)))
            assertDoesNotThrow(() -> ResourceIdentifier.require(value));
        for (String value : java.util.List.of("", "platformUsers", "identity.global.read", "user_name", "access:user:read", "double--dash", "-leading", "trailing-", "space name", "name\n", "a".repeat(101)))
            assertThrows(IllegalArgumentException.class, () -> ResourceIdentifier.require(value), value);
        assertThrows(IllegalArgumentException.class, () -> ResourceIdentifier.require(null));
    }
    @Test void everyWriteDefinitionUsesTheSameIdentifierContract() {
        assertThrows(IllegalArgumentException.class, () -> new CarrierCommands.UiAction("dot.name", "名称", "create", "/example", "UI_ACTION", null, null, 0, true));
        assertThrows(IllegalArgumentException.class, () -> new CarrierCommands.UiAction("name", "名称", "bad--key", "/example", "UI_ACTION", null, null, 0, true));
        assertThrows(IllegalArgumentException.class, () -> new CarrierCommands.ApiEndpoint("CamelName", "名称", "/sys/example/{id}", "GET", true));
        assertThrows(IllegalArgumentException.class, () -> new MenuCommands.Definition("menu.name", "名称", "/example", "", true, 0, "", "", false, false, 1, null, true));
        var api = new CarrierCommands.ApiEndpoint("api-resource", "名称", "/sys/example/{recordId}", "GET", true);
        assertEquals("/sys/example/{recordId}", api.uri());
        assertDoesNotThrow(() -> new CarrierCommands.Query("historical.name", null, 10, 0, null));
    }
}
