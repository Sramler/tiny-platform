package com.tiny.platform.examples.mysql;

import com.tiny.platform.examples.mysql.infrastructure.ExampleParameters;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ExampleParametersTest {
    @Test void acceptsTaskAndChainMetadataWithoutMutatingBusinessParameters() {
        var task = Map.<String,Object>of("dataset", "e2e_unload_12345678");
        var chain = Map.<String,Object>of("dataset", "e2e_unload_12345678", "batchDate", "2026-09-21");
        assertDoesNotThrow(() -> ExampleParameters.require(task, Set.of("dataset")));
        assertDoesNotThrow(() -> ExampleParameters.require(chain, Set.of("dataset")));
        assertEquals("2026-09-21", chain.get("batchDate"));
    }
    @Test void rejectsUnknownBusinessOverridesAndInvalidMetadata() {
        for (var params : java.util.List.of(
                Map.<String,Object>of("dataset", "e2e_unload_12345678", "sql", "SELECT 1"),
                Map.<String,Object>of("dataset", "e2e_unload_12345678", "batchDate", "2026-02-30"),
                Map.<String,Object>of("batchDate", "2026-09-21"))) {
            assertThrows(RuntimeException.class, () -> ExampleParameters.require(params, Set.of("dataset")));
        }
    }
}
