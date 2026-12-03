package com.tiny.platform.core.dict.persistence;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

@Converter
public class DictJsonStringConverter implements AttributeConverter<Map<String, Object>, String> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(Map<String, Object> attribute) {
        try {
            return MAPPER.writeValueAsString(attribute == null ? Map.of() : attribute);
        } catch (Exception ex) {
            throw new IllegalArgumentException("Unable to serialize dictionary extension attributes", ex);
        }
    }

    @Override
    public Map<String, Object> convertToEntityAttribute(String value) {
        if (value == null || value.isBlank()) return Map.of();
        try {
            return MAPPER.readValue(value, new TypeReference<Map<String, Object>>() {});
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("Unable to deserialize dictionary extension attributes", ex);
        }
    }
}
