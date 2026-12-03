package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class RequirementsRevisionContractTest {
    @Test void sharedCommandRequiresExplicitCanonicalStringRevision() {
        var mapper=new ObjectMapper();
        for(Class<?> type: new Class<?>[]{ResourceRequirements.class}) {
            for(String invalid: new String[]{"{\"values\":[]}","{\"expectedRevision\":0,\"values\":[]}","{\"expectedRevision\":\"01\",\"values\":[]}","{\"expectedRevision\":null,\"values\":[]}"})
                assertThrows(Exception.class,()->mapper.readValue(invalid,type));
            assertNotNull(mapper.readValue("{\"expectedRevision\":\"0\",\"values\":[]}",type));
            assertThrows(Exception.class,()->mapper.readValue("{\"expectedRevision\":\"0\",\"values\":[],\"permissionName\":\"injected\"}",type));
        }
    }
    @Test void preservesGroupsNegationAndRejectsCoercionAcrossAllCarrierEndpoints() throws Exception {
        var mapper = new ObjectMapper();
        String atom = "{\"requiredPermissionId\":17,\"group\":2,\"negated\":true}";
        String json = "{\"expectedRevision\":\"9\",\"values\":[" + atom + "]}";
        var command = mapper.readValue(json, ResourceRequirements.class);
        assertEquals(command, mapper.readValue(mapper.writeValueAsString(command), ResourceRequirements.class));
        assertTrue(command.values().getFirst().negated());
        assertEquals(2, command.values().getFirst().group());
        for (String invalid : java.util.List.of(atom.replace(":17", ":17.5"), atom.replace(":2", ":16"),
                atom.replace(":true", ":1"), atom.replace(":17", ":\"17\""),
                atom.replace("\"negated\":true", "\"negated\":true,\"tenantId\":1")))
            assertThrows(Exception.class, () -> mapper.readValue(invalid, ResourceRequirements.Requirement.class));
        assertThrows(IllegalArgumentException.class, () -> new ResourceRequirements("0",
                java.util.stream.IntStream.range(1, 66).mapToObj(i -> new ResourceRequirements.Requirement(i, 0, false)).toList()));
        assertNotNull(com.tiny.platform.application.controller.menu.MenuController.class.getMethod("requirements", long.class, ResourceRequirements.class));
        assertNotNull(com.tiny.platform.application.controller.resource.UiActionController.class.getMethod("requirements", long.class, ResourceRequirements.class));
        assertNotNull(com.tiny.platform.application.controller.resource.ApiEndpointController.class.getMethod("requirements", long.class, ResourceRequirements.class));
    }

}
