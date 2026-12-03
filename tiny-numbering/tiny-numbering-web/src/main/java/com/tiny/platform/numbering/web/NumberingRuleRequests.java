package com.tiny.platform.numbering.web;

import com.tiny.platform.numbering.api.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** Strict JSON boundary; owner, actor and policy facts are never accepted from the caller. */
final class NumberingRuleRequests {
    private NumberingRuleRequests() {}
    static String text(Object value){if(value==null)return null;if(value instanceof String s)return s;throw new IllegalArgumentException("JSON string required");}
    static long number(Object value){if(!(value instanceof Number n))throw new IllegalArgumentException("Explicit JSON integer required");try{return new BigDecimal(n.toString()).longValueExact();}catch(ArithmeticException e){throw new IllegalArgumentException("Exact integer required",e);}}
    static int integer(Object value){return Math.toIntExact(number(value));}
    static Long optionalNumber(Object value){return value==null?null:number(value);}
    static boolean flag(Object value){if(value instanceof Boolean b)return b;throw new IllegalArgumentException("Explicit boolean required");}
    static Instant instant(Object value){return value==null?null:Instant.parse(text(value));}
    static <T extends Enum<T>> T enumeration(Class<T> type,Object value){return Enum.valueOf(type,Objects.requireNonNull(text(value)));}
    static Set<String> strings(Object value){if(!(value instanceof List<?> list)||list.size()>32)throw new IllegalArgumentException("Bounded array required");var result=new LinkedHashSet<String>();for(Object entry:list)if(!result.add(Objects.requireNonNull(text(entry))))throw new IllegalArgumentException("Distinct strings required");return Set.copyOf(result);}
    static Map<String,String> variables(Object value){if(!(value instanceof Map<?,?> map)||map.size()>32)throw new IllegalArgumentException("Bounded variables required");var result=new HashMap<String,String>();map.forEach((key,entry)->result.put(Objects.requireNonNull(text(key)),Objects.requireNonNull(text(entry))));return Map.copyOf(result);}
    static void unknown(String key,Object value){throw new IllegalArgumentException("Unsupported numbering request attribute");}
    private static void keys(Map<String,Object> map,String... keys){var allowed=Set.of(keys);if(!allowed.containsAll(map.keySet()))throw new IllegalArgumentException("Unsupported numbering request attribute");}
    static SaveStructuredNumberingRuleDraftCommand structured(Map<String,Object> map) {
        keys(map,"ruleCode","encodingMode","duplicatePolicy","gapPolicy","synchronizationPolicy","identifier","resetCycle","timezone","initialValue","step","maxValue","elements");
        if(!(map.get("elements") instanceof List<?> raw)||raw.isEmpty()||raw.size()>64)throw new IllegalArgumentException("1..64 elements required");var elements=new ArrayList<NumberingElementDefinition>();
        for(Object value:raw){if(!(value instanceof Map<?,?> object))throw new IllegalArgumentException("Element object required");var element=new HashMap<String,Object>();object.forEach((key,item)->element.put(Objects.requireNonNull(text(key)),item));
            keys(element,"elementId","order","type","literal","sourceRef","format","length","separatorBefore","separatorAfter","paddingDirection","paddingChar","overflowPolicy","defaultValue","includedInSequencePartition");
            String pad=text(element.get("paddingChar"));if(pad!=null&&pad.length()!=1)throw new IllegalArgumentException("Single padding character required");
            elements.add(new NumberingElementDefinition(text(element.get("elementId")),integer(element.get("order")),enumeration(NumberingElementType.class,element.get("type")),text(element.get("literal")),text(element.get("sourceRef")),text(element.get("format")),element.get("length")==null?null:integer(element.get("length")),text(element.get("separatorBefore")),text(element.get("separatorAfter")),element.get("paddingDirection")==null?null:enumeration(PaddingDirection.class,element.get("paddingDirection")),pad==null?null:pad.charAt(0),element.get("overflowPolicy")==null?null:enumeration(OverflowPolicy.class,element.get("overflowPolicy")),text(element.get("defaultValue")),flag(element.get("includedInSequencePartition"))));
        }
        return new SaveStructuredNumberingRuleDraftCommand(text(map.get("ruleCode")),enumeration(EncodingMode.class,map.get("encodingMode")),enumeration(DuplicatePolicy.class,map.get("duplicatePolicy")),enumeration(GapPolicy.class,map.get("gapPolicy")),enumeration(NumberSynchronizationPolicy.class,map.get("synchronizationPolicy")),flag(map.get("identifier")),text(map.get("resetCycle")),text(map.get("timezone")),number(map.get("initialValue")),integer(map.get("step")),optionalNumber(map.get("maxValue")),elements);
    }
}
