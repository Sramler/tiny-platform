package com.tiny.platform.infrastructure.scheduling.pbac;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.*;
import org.quartz.CronExpression;
import tools.jackson.databind.*;

/** Complete root definition; publication and graph changes use separate commands. */
public record SchedulingChainDefinition(String code,String name,String description,boolean enabled,
        String cronExpression,String cronTimezone,Integer fixedRateSeconds,String executionStrategy,
        String misfireStrategy,String failureScheduleStrategy,String chainParams,String parameterStrategy,int batchDateOffset,String executionAuthorityUntil) {
    private static final Set<String> FIELDS=Set.of("code","name","description","enabled","cronExpression","cronTimezone","fixedRateSeconds","executionStrategy","misfireStrategy","failureScheduleStrategy","chainParams","parameterStrategy","batchDateOffset","executionAuthorityUntil");
    private static final ObjectMapper JSON=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder()
        .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(32768).build()).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    public SchedulingChainDefinition {
        if(executionAuthorityUntil!=null){if(!executionAuthorityUntil.endsWith("Z")||executionAuthorityUntil.length()>40)throw new IllegalArgumentException("Explicit UTC deadline required");var parsed=java.time.Instant.parse(executionAuthorityUntil);if(parsed.getNano()%1000!=0)throw new IllegalArgumentException("Deadline exceeds microsecond precision");executionAuthorityUntil=parsed.toString();}
        boolean automatic=enabled&&(cronExpression!=null||fixedRateSeconds!=null);
        if(automatic && executionAuthorityUntil==null)throw new IllegalArgumentException("Automatic chain requires explicit execution authority deadline");
        if(!automatic && executionAuthorityUntil!=null)throw new IllegalArgumentException("Inactive automatic chain must clear execution authority deadline");
        canonical(code,128,"code");canonical(name,128,"name");bounded(description,32768,"description");
        canonical(cronTimezone,64,"cronTimezone");ZoneId.of(cronTimezone);
        if(cronExpression!=null){canonical(cronExpression,120,"cronExpression");if(!CronExpression.isValidExpression(cronExpression))throw new IllegalArgumentException("Valid Cron required");}
        if(fixedRateSeconds!=null&&fixedRateSeconds<1)throw new IllegalArgumentException("Positive interval required");
        if(cronExpression!=null&&fixedRateSeconds!=null)throw new IllegalArgumentException("Cron and fixed rate are exclusive");
        require(executionStrategy,Set.of("NEW","RESUME_TODAY","RESUME_LATEST"));require(misfireStrategy,Set.of("DO_NOTHING","FIRE_ONCE_NOW"));
        require(failureScheduleStrategy,Set.of("CONTINUE","STOP"));require(parameterStrategy,Set.of("MERGE","NONE"));
        if(batchDateOffset < -36600||batchDateOffset>36600)throw new IllegalArgumentException("Batch date offset exceeds budget");
        bounded(chainParams,32768,"chainParams");if(chainParams==null||chainParams.isBlank()||!JSON.readTree(chainParams).isObject())throw new IllegalArgumentException("Chain params must be a JSON object");
    }
    public static SchedulingChainDefinition parse(JsonNode node){
        if(node==null||!node.isObject()||!new HashSet<>(node.propertyNames()).equals(FIELDS))throw new IllegalArgumentException("Exact chain definition fields required");
        JsonNode enabled=node.get("enabled"),rate=node.get("fixedRateSeconds"),offset=node.get("batchDateOffset");
        if(!enabled.isBoolean())throw new IllegalArgumentException("Boolean enabled required");
        if(!rate.isNull()&&(!rate.isIntegralNumber()||!rate.canConvertToInt()))throw new IllegalArgumentException("Integer/null fixed rate required");
        if(!offset.isIntegralNumber()||!offset.canConvertToInt())throw new IllegalArgumentException("Integer batch offset required");
        return new SchedulingChainDefinition(text(node,"code",false),text(node,"name",false),text(node,"description",true),enabled.booleanValue(),text(node,"cronExpression",true),text(node,"cronTimezone",false),rate.isNull()?null:rate.intValue(),text(node,"executionStrategy",false),text(node,"misfireStrategy",false),text(node,"failureScheduleStrategy",false),text(node,"chainParams",false),text(node,"parameterStrategy",false),offset.intValue(),text(node,"executionAuthorityUntil",true));
    }
    private static String text(JsonNode n,String key,boolean nullable){JsonNode value=n.get(key);if(nullable&&value.isNull())return null;if(!value.isString())throw new IllegalArgumentException("String required: "+key);return value.stringValue();}
    private static void canonical(String value,int max,String key){if(value==null||value.isBlank()||value.length()>max||!value.equals(value.trim())||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Canonical "+key+" required");}
    private static void bounded(String value,int max,String key){if(value!=null&&value.getBytes(StandardCharsets.UTF_8).length>max)throw new IllegalArgumentException(key+" exceeds UTF-8 budget");}
    private static void require(String value,Set<String> allowed){if(value==null||!allowed.contains(value))throw new IllegalArgumentException("Unsupported chain strategy");}
}
