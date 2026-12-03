package com.tiny.web.sys.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonStringConverterTest {
    private final JsonStringConverter converter = new JsonStringConverter();

    @Test
    void preservesNestedValuesThroughJsonRoundTrip() {
        Map<String, Object> values = Map.of("name", "测试", "enabled", true,
                "count", 3, "roles", List.of("reader"), "nested", Map.of("value", "ok"));
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(values)))
                .isEqualTo(values);
    }

    @Test
    void preservesEmptyAndMalformedInputBehavior() {
        assertThat(converter.convertToDatabaseColumn(null)).isEqualTo("{}");
        assertThat(converter.convertToEntityAttribute(null)).isEmpty();
        assertThat(converter.convertToEntityAttribute("")).isEmpty();
        assertThat(converter.convertToEntityAttribute("{invalid")).isEmpty();
    }
}
