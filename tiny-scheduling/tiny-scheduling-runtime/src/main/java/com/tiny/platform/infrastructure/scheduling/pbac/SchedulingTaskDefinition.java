package com.tiny.platform.infrastructure.scheduling.pbac;

import com.tiny.platform.infrastructure.scheduling.service.TaskRouteStrategy;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import org.quartz.CronExpression;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Complete definition for PBAC commands. Identity, scope and revision are server-owned. */
public record SchedulingTaskDefinition(
        String code, String name, String description, String executor, String owner,
        String params, String paramSchema, int timeoutSec, int maxRetry, String retryPolicy,
        String blockStrategy, String routeStrategy, boolean enabled, String scheduleType,
        boolean autoScheduleEnabled, String scheduleConfig, String scheduleTimezone, String misfireStrategy, String executionAuthorityUntil) {
    private static final ObjectMapper STRICT_JSON = tools.jackson.databind.json.JsonMapper.builder(
            tools.jackson.core.json.JsonFactory.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(32768).build()).build())
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Set<String> FIELDS = Set.of("code", "name", "description", "executor", "owner",
            "params", "paramSchema", "timeoutSec", "maxRetry", "retryPolicy", "blockStrategy", "routeStrategy",
            "enabled", "scheduleType", "autoScheduleEnabled", "scheduleConfig", "scheduleTimezone", "misfireStrategy", "executionAuthorityUntil");

    public SchedulingTaskDefinition {
        if(executionAuthorityUntil!=null){if(!executionAuthorityUntil.endsWith("Z")||executionAuthorityUntil.length()>40)throw new IllegalArgumentException("Explicit UTC deadline required");var parsed=java.time.Instant.parse(executionAuthorityUntil);if(parsed.getNano()%1000!=0)throw new IllegalArgumentException("Deadline exceeds microsecond precision");executionAuthorityUntil=parsed.toString();}
        if(autoScheduleEnabled && executionAuthorityUntil==null)throw new IllegalArgumentException("Automatic scheduling requires explicit execution authority deadline");
        if(!autoScheduleEnabled && executionAuthorityUntil!=null)throw new IllegalArgumentException("Inactive automatic scheduling must clear execution authority deadline");
        canonical(code, 128, "code"); canonical(name, 128, "name"); canonical(executor, 255, "executor");
        bounded(description, 32768, "description"); bounded(owner, 512, "owner");
        bounded(params, 32768, "params"); bounded(paramSchema, 32768, "paramSchema"); bounded(retryPolicy, 1024, "retryPolicy");
        if (timeoutSec < 0 || timeoutSec > 86400 || maxRetry < 0 || maxRetry > 100)
            throw new IllegalArgumentException("Task timeout/retry limit exceeded");
        if (blockStrategy == null || !Set.of("WAIT", "DISCARD", "COVER").contains(blockStrategy))
            throw new IllegalArgumentException("Unsupported block strategy");
        if (routeStrategy == null) throw new IllegalArgumentException("Route strategy required");
        TaskRouteStrategy.valueOf(routeStrategy);
        if (scheduleType == null || !Set.of("NONE", "CRON", "FIX_RATE").contains(scheduleType))
            throw new IllegalArgumentException("Unsupported schedule type");
        if (misfireStrategy == null || !Set.of("DO_NOTHING", "FIRE_ONCE_NOW").contains(misfireStrategy))
            throw new IllegalArgumentException("Unsupported misfire strategy");
        canonical(scheduleTimezone, 64, "scheduleTimezone"); ZoneId.of(scheduleTimezone);
        if (scheduleConfig == null || scheduleConfig.length() > 128 || !scheduleConfig.equals(scheduleConfig.trim()))
            throw new IllegalArgumentException("Canonical schedule config required");
        if ("NONE".equals(scheduleType)) {
            if (autoScheduleEnabled || !scheduleConfig.isEmpty()) throw new IllegalArgumentException("NONE requires automatic scheduling off and empty config");
        } else if ("FIX_RATE".equals(scheduleType)) {
            if (!scheduleConfig.matches("[1-9][0-9]{0,9}")) throw new IllegalArgumentException("Positive canonical interval required");
            if (Long.parseLong(scheduleConfig) > Integer.MAX_VALUE) throw new IllegalArgumentException("Interval out of range");
        } else if (!CronExpression.isValidExpression(scheduleConfig)) throw new IllegalArgumentException("Valid Cron required");
    }

    public static SchedulingTaskDefinition parse(JsonNode input, ObjectMapper mapper) {
        if (input == null || !input.isObject() || !new HashSet<>(input.propertyNames()).equals(FIELDS))
            throw new IllegalArgumentException("Exact task definition fields required");
        String params = jsonObject(input, "params", false, mapper);
        String schema = jsonObject(input, "paramSchema", true, mapper);
        String retry = jsonObject(input, "retryPolicy", true, mapper);
        if (retry != null) {
            JsonNode policy = STRICT_JSON.readTree(retry);
            if (!new HashSet<>(policy.propertyNames()).equals(Set.of("delaySec")))
                throw new IllegalArgumentException("Retry policy only accepts delaySec");
            integer(policy, "delaySec", 1, 86400);
        }
        return new SchedulingTaskDefinition(text(input,"code",false), text(input,"name",false),
                text(input,"description",true), text(input,"executor",false), text(input,"owner",true),
                params, schema, integer(input,"timeoutSec",0,86400), integer(input,"maxRetry",0,100), retry,
                text(input,"blockStrategy",false),text(input,"routeStrategy",false),flag(input,"enabled"),
                text(input,"scheduleType",false),flag(input,"autoScheduleEnabled"),text(input,"scheduleConfig",false),
                text(input,"scheduleTimezone",false),text(input,"misfireStrategy",false),text(input,"executionAuthorityUntil",true));
    }
    private static String jsonObject(JsonNode input, String key, boolean nullable, ObjectMapper mapper) {
        String value = text(input,key,nullable);
        bounded(value, key.equals("retryPolicy") ? 1024 : 32768, key);
        if (value != null && (value.isBlank() || !STRICT_JSON.readTree(value).isObject()))
            throw new IllegalArgumentException("JSON object required: " + key);
        return value;
    }
    private static String text(JsonNode input, String key, boolean nullable) {
        JsonNode value = input.get(key);
        if (value == null) throw new IllegalArgumentException("Missing field: " + key);
        if (nullable && value.isNull()) return null;
        if (!value.isString()) throw new IllegalArgumentException("String required: " + key);
        return value.stringValue();
    }
    private static int integer(JsonNode input, String key, int min, int max) {
        JsonNode value = input.get(key);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < min || value.intValue() > max)
            throw new IllegalArgumentException("Bounded integer required: " + key);
        return value.intValue();
    }
    private static boolean flag(JsonNode input, String key) {
        JsonNode value = input.get(key);
        if (value == null || !value.isBoolean()) throw new IllegalArgumentException("Boolean required: " + key);
        return value.booleanValue();
    }
    private static void canonical(String value, int max, String key) {
        if (value == null || value.isBlank() || value.length() > max || !value.equals(value.trim()) || value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Canonical field required: " + key);
    }
    private static void bounded(String value, int bytes, String key) {
        if (value != null && value.getBytes(StandardCharsets.UTF_8).length > bytes)
            throw new IllegalArgumentException("UTF-8 field limit exceeded: " + key);
    }
}
