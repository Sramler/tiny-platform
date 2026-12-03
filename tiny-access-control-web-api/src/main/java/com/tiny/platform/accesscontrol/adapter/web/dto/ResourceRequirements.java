package com.tiny.platform.accesscontrol.adapter.web.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Shared access-requirement command; ownership and execution authorization remain server-side. */
public record ResourceRequirements(String expectedRevision, List<Requirement> values) {
    public ResourceRequirements {
        RequirementsView.requireRevision(expectedRevision);
        if (values == null || values.size() > 64 || values.stream().anyMatch(Objects::isNull)
                || values.stream().map(value -> value.group() + ":" + value.requiredPermissionId())
                    .distinct().count() != values.size()) {
            throw new IllegalArgumentException("Explicit bounded distinct requirements required");
        }
        if(values.stream().anyMatch(value->value.fixedGrantCondition()!=null) && values.stream().map(Requirement::group).distinct().count()!=1)
            throw new IllegalArgumentException("Fixed prerequisites require a single explicit requirement group");
        values = List.copyOf(values);
    }

    @JsonCreator
    public static ResourceRequirements json(@JsonProperty("expectedRevision") Object revision,
                                            @JsonProperty("values") List<Requirement> values) {
        if (!(revision instanceof String text)) {
            throw new IllegalArgumentException("Explicit string requirements revision required");
        }
        return new ResourceRequirements(text, values);
    }

    @JsonAnySetter public void unknown(String key, Object value) { reject(); }

    public record Requirement(long requiredPermissionId, int group, boolean negated, String fixedGrantCondition) {
        public Requirement(long permission,int group,boolean negated){this(permission,group,negated,null);}
        public Requirement {
            if (requiredPermissionId <= 0 || group < 0 || group > 15 || fixedGrantCondition!=null && (negated || fixedGrantCondition.isBlank() || fixedGrantCondition.length()>65536)) {
                throw new IllegalArgumentException("Invalid requirement identity or group");
            }
        }

        @JsonCreator
        public static Requirement json(@JsonProperty("requiredPermissionId") Object id,
                                       @JsonProperty("group") Object group,
                                       @JsonProperty("negated") Object negated, @JsonProperty("fixedGrantCondition") Object fixedGrantCondition) {
            if (!(negated instanceof Boolean flag)) {
                throw new IllegalArgumentException("Explicit boolean required");
            }
            if(fixedGrantCondition!=null && !(fixedGrantCondition instanceof String))throw new IllegalArgumentException("Fixed condition must be an explicit document");
            return new Requirement(number(id), Math.toIntExact(number(group)), flag, (String)fixedGrantCondition);
        }

        @JsonAnySetter public void unknown(String key, Object value) { reject(); }
    }

    private static long number(Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("Explicit integer required");
        try {
            return new BigDecimal(number.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException("Exact integer required", invalid);
        }
    }

    private static void reject() { throw new IllegalArgumentException("Unsupported requirement attribute"); }
}
