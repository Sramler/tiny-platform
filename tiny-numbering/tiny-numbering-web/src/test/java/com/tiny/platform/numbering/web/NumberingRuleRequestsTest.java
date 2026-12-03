package com.tiny.platform.numbering.web;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
class NumberingRuleRequestsTest {
    private final ObjectMapper mapper=new ObjectMapper();
    @Test void rejectsForgedOwnerMissingLockAndScalarCoercion() {
        assertEquals(2,mapper.readValue("{\"expectedLockVersion\":2}",NumberingRuleController.PublishRequest.class).expectedLockVersion());
        for(String json:java.util.List.of("{}","{\"expectedLockVersion\":\"2\"}","{\"expectedLockVersion\":2.5}","{\"expectedLockVersion\":2,\"tenantId\":22}","{\"expectedLockVersion\":9223372036854775808}"))assertThrows(RuntimeException.class,()->mapper.readValue(json,NumberingRuleController.PublishRequest.class));
        assertThrows(RuntimeException.class,()->mapper.readValue("{\"sampleSequence\":1,\"variables\":{\"code\":3}}",NumberingRuleController.PreviewRequest.class));
    }
    @Test void rejectsStructuredUnknownFieldsAndUnboundedOrCoercedElements() {
        assertThrows(IllegalArgumentException.class,()->NumberingRuleRequests.structured(Map.of("tenantId",21)));
        assertThrows(IllegalArgumentException.class,()->NumberingRuleRequests.structured(Map.of("elements",java.util.List.of())));
        assertThrows(IllegalArgumentException.class,()->NumberingRuleRequests.flag("true"));
        assertThrows(IllegalArgumentException.class,()->NumberingRuleRequests.number("1"));
    }
}
