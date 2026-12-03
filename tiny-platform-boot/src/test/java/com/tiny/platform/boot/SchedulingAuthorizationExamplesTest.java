package com.tiny.platform.boot;

import com.tiny.platform.infrastructure.scheduling.pbac.SchedulingTaskDefinition;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class SchedulingAuthorizationExamplesTest {
    @Test void examplesUseActualTaskCommandContractAndCannotStartAutomatically() throws Exception {
        var mapper = JsonMapper.builder().build();
        var document = mapper.readTree(Files.readString(Path.of("../examples/scheduling-handler/src/main/resources/scheduling-demo/authorization-cases.json")));
        assertEquals("PLATFORM", document.path("scope").asText());
        assertFalse(document.path("automaticSubmission").asBoolean());
        var combinations = new HashSet<String>();
        var identifiers = new HashSet<String>();
        for (var example : document.path("cases")) {
            var definition = SchedulingTaskDefinition.parse(example.path("definition"), mapper);
            assertFalse(definition.enabled());
            assertFalse(definition.autoScheduleEnabled());
            assertEquals("NONE", definition.scheduleType());
            assertNull(definition.executionAuthorityUntil());
            assertEquals(0, definition.maxRetry());
            assertTrue(identifiers.add(definition.code()));
            assertTrue(combinations.add(example.path("mode").asText() + ":" + example.path("resultMode").asText()));
            var parameters = mapper.readTree(definition.params());
            assertEquals(example.path("expectedSum").asInt(), parameters.path("left").asInt() + parameters.path("right").asInt());
            assertTrue(definition.executor().startsWith(example.path("mode").asText().toLowerCase() + ":"));
        }
        assertEquals(java.util.Set.of("BEAN:SYNC", "BEAN:CALLBACK", "HTTP:SYNC", "HTTP:CALLBACK", "GRPC:SYNC", "GRPC:CALLBACK", "SHELL:SYNC", "SHELL:CALLBACK"), combinations);
    }
}
