package com.tiny.platform.examples.mysql.infrastructure;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Explicit chain envelope metadata; never a business-date or SQL override. */
public final class ExampleParameters {
    private ExampleParameters() {}

    public static void require(Map<String, Object> parameters, Set<String> businessKeys) {
        if (parameters == null) throw new IllegalArgumentException("Example parameters required");
        var keys = new HashSet<>(parameters.keySet());
        if (keys.remove("batchDate")) {
            Object value = parameters.get("batchDate");
            if (!(value instanceof String date) || !date.matches("\\d{4}-\\d{2}-\\d{2}")) {
                throw new IllegalArgumentException("Invalid chain batchDate metadata");
            }
            LocalDate.parse(date);
        }
        if (!keys.equals(businessKeys)) throw new IllegalArgumentException("Unsupported example business parameters");
    }
}
