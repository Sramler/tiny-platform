package com.tiny.platform.workflow.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Canonical submitted business input. Approval variables cannot rewrite this input. */
public final class WorkflowBusinessInput {
    private WorkflowBusinessInput() {}
    private static final java.util.Set<String> SERVER_START_FIELDS=java.util.Set.of("tpProcessKey","tpWorkflowStatus","tpStartedBy","tpBusinessRequestId");
    private static final java.util.Set<String> APPROVAL_FIELDS=java.util.Set.of("decision","approvalResult","comment","approvalComment");
    public static Map<String,Object> submitted(Map<String,Object> variables) {
        var result=new TreeMap<String,Object>();
        if(variables==null) return Collections.emptyMap();
        if(variables.size()>256) throw new IllegalArgumentException("Business input field budget exceeded");
        variables.forEach((key,value)->{
            if(key==null || key.isBlank() || key.length()>128) throw new IllegalArgumentException("Canonical business input key required");
            if(key.startsWith("tp") && !SERVER_START_FIELDS.contains(key)) throw new IllegalArgumentException("Unregistered server business input key");
            if(!SERVER_START_FIELDS.contains(key)) result.put(key,canonical(value,0));
        });
        return Collections.unmodifiableMap(result);
    }
    public static void requireApprovalFields(Map<String,Object> variables) {
        if(variables!=null && !APPROVAL_FIELDS.containsAll(variables.keySet())) {
            throw new IllegalArgumentException("Approval only accepts decision and comment; submitted business input is immutable");
        }
    }
    public static Map<String,Object> original(Map<String,Object> current,List<String> submittedKeys) {
        var selected=new LinkedHashMap<String,Object>();
        for(var key:submittedKeys) {
            if(!current.containsKey(key)) throw new IllegalArgumentException("Submitted business input is missing");
            selected.put(key,current.get(key));
        }
        return submitted(selected);
    }
    private static Object canonical(Object value,int depth) {
        if(depth>16) throw new IllegalArgumentException("Business input nesting budget exceeded");
        if(value==null || value instanceof String || value instanceof Boolean) return value;
        if(value instanceof Number number) {
            if(number instanceof Double d && !Double.isFinite(d) || number instanceof Float f && !Float.isFinite(f))
                throw new IllegalArgumentException("Finite JSON number required");
            return new java.math.BigDecimal(number.toString()).stripTrailingZeros();
        }
        if(value instanceof List<?> list) {
            if(list.size()>4096) throw new IllegalArgumentException("Business input collection budget exceeded");
            return list.stream().map(item->canonical(item,depth+1)).toList();
        }
        if(value instanceof Map<?,?> map) {
            if(map.size()>256) throw new IllegalArgumentException("Business input object budget exceeded");
            var sorted=new TreeMap<String,Object>();
            map.forEach((key,item)->{
                if(!(key instanceof String text) || text.isBlank() || text.length()>128) throw new IllegalArgumentException("JSON object key required");
                sorted.put(text,canonical(item,depth+1));
            });
            return Collections.unmodifiableMap(sorted);
        }
        throw new IllegalArgumentException("Typed JSON business input required");
    }
}
