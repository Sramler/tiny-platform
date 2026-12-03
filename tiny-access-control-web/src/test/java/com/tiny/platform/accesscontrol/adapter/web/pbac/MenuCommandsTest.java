package com.tiny.platform.accesscontrol.adapter.web.pbac;

import com.tiny.platform.accesscontrol.adapter.web.dto.ResourceRequirements;

import com.tiny.platform.accesscontrol.adapter.web.dto.MenuCommands;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class MenuCommandsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private static final String DEFINITION = """
        {"name":"test","title":"Test","url":"/test","icon":"","showIcon":true,
         "sort":1,"component":"","redirect":"","hidden":false,"keepAlive":false,
         "type":1,"parentId":null,"enabled":true}
        """;
    @Test void rejectsOwnerIdentityLegacyBindingsAndScalarCoercion() {
        assertEquals("test", mapper.readValue(DEFINITION, MenuCommands.Definition.class).name());
        for (String json : java.util.List.of(
                DEFINITION.replace("\"sort\":1", "\"sort\":\"1\""),
                DEFINITION.replace("\"enabled\":true", "\"enabled\":1"),
                DEFINITION.replace("\"parentId\":null", "\"parentId\":0"),
                DEFINITION.replace("\"type\":1", "\"type\":2"),
                DEFINITION.replace("/test", "//external"),
                DEFINITION.replace("\"name\":\"test\"", "\"tenantId\":21,\"name\":\"test\"")))
            assertThrows(RuntimeException.class, () -> mapper.readValue(json, MenuCommands.Definition.class));
        for (String field : java.util.List.of("permission", "permissionId", "requiredPermissionId", "id", "tenantId"))
            assertThrows(RuntimeException.class, () -> mapper.readValue(
                "{\"definition\":" + DEFINITION + ",\"" + field + "\":1}", MenuCommands.Mutation.class));
    }
    @Test void attributeMutationCannotAlsoChangeBusinessRequirements() {
        assertEquals("test",mapper.readValue("{\"definition\":"+DEFINITION+"}",MenuCommands.Mutation.class).definition().name());
        for(String value:java.util.List.of("null","{\"expectedRevision\":\"0\",\"values\":[]}"))
            assertThrows(RuntimeException.class,()->mapper.readValue("{\"definition\":"+DEFINITION+",\"requirements\":"+value+"}",MenuCommands.Mutation.class));
    }
    @Test void requiresExplicitCompleteRequirementsAndExactIds() {
        String atom = "{\"requiredPermissionId\":1,\"group\":0,\"negated\":false}";
        assertEquals(1, mapper.readValue("{\"expectedRevision\":\"0\",\"values\":[" + atom + "]}", ResourceRequirements.class).values().size());
        assertTrue(mapper.readValue("{\"expectedRevision\":\"0\",\"values\":[]}", ResourceRequirements.class).values().isEmpty());
        for (String json : java.util.List.of("{}", "{\"expectedRevision\":\"0\",\"values\":null}",
                "{\"expectedRevision\":\"0\",\"values\":[" + atom + "," + atom.replace("false", "true") + "]}",
                "{\"expectedRevision\":\"0\",\"values\":[" + atom.replace("requiredPermissionId", "permissionId") + "]}",
                "{\"expectedRevision\":\"0\",\"values\":[" + atom.replace(":1,", ":9223372036854775808,") + "]}"))
            assertThrows(RuntimeException.class, () -> mapper.readValue(json, ResourceRequirements.class));
        for (String json : java.util.List.of("{}", "{\"ids\":[1,1]}", "{\"ids\":[1,0]}", "{\"ids\":[\"1\"]}", "{\"ids\":[1.5]}"))
            assertThrows(RuntimeException.class, () -> mapper.readValue(json, MenuCommands.Batch.class));
    }
}
