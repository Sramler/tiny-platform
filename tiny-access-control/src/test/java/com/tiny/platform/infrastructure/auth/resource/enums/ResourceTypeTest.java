package com.tiny.platform.infrastructure.auth.resource.enums;

import com.tiny.platform.accesscontrol.domain.model.ResourceType;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class ResourceTypeTest {
    @Test void mapsStableCarrierCodesAndRejectsUnknownValues() {
        assertEquals(ResourceType.DIRECTORY, ResourceType.fromCode(null));
        assertEquals(ResourceType.API, ResourceType.fromCode(3));
        assertThrows(IllegalArgumentException.class, () -> ResourceType.fromCode(99));
    }
}
