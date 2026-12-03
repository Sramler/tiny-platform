package com.tiny.platform.infrastructure.scheduling.service;

import com.tiny.platform.infrastructure.scheduling.model.*;
import com.tiny.platform.infrastructure.scheduling.exception.SchedulingExceptions;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;

/** Business rules shared by manual and scheduled chain dispatch. JSON merges are shallow and explicit. */
public final class TaskChainPolicy {
    private TaskChainPolicy() {}
    @SuppressWarnings("unchecked")
    public static Map<String,Object> object(String json, ObjectMapper mapper) {
        if (json==null || json.isBlank()) return new LinkedHashMap<>();
        try {
            Object value=mapper.readValue(json, Object.class);
            if (value instanceof Map<?,?> map) return new LinkedHashMap<>((Map<String,Object>)map);
        } catch (Exception ignored) { }
        throw SchedulingExceptions.validation("链路和节点参数必须为 JSON 对象");
    }
    public static ZoneId zone(SchedulingChain chain) {
        return chain.getCronTimezone()==null || chain.getCronTimezone().isBlank()
                ? ZoneId.systemDefault() : ZoneId.of(chain.getCronTimezone());
    }
    public static void snapshot(SchedulingChain chain, SchedulingChainRun run, ObjectMapper mapper, Instant now) {
        run.setBatchDate(now.atZone(zone(chain)).toLocalDate().plusDays(chain.getBatchDateOffset()));
        Map<String,Object> params="NONE".equals(chain.getParameterStrategy()) ? new LinkedHashMap<>() : object(chain.getChainParams(),mapper);
        params.put("batchDate",run.getBatchDate().toString());
        run.setChainParamsSnapshot(mapper.writeValueAsString(params));
        run.setFailureScheduleStrategySnapshot(chain.getFailureScheduleStrategy());
    }
    public static String nodeParams(SchedulingChainRun run, String defaults, String overrides, ObjectMapper mapper) {
        Map<String,Object> merged=object(defaults,mapper);
        merged.putAll(object(run.getChainParamsSnapshot(),mapper));
        merged.putAll(object(overrides,mapper));
        return mapper.writeValueAsString(merged);
    }
    public static boolean isToday(SchedulingChainRun run, SchedulingChain chain, Instant now) {
        return run.getCreatedAt()!=null && run.getCreatedAt().atZone(ZoneId.systemDefault()).withZoneSameInstant(zone(chain))
                .toLocalDate().equals(now.atZone(zone(chain)).toLocalDate());
    }
}
