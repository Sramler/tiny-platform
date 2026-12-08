package com.tiny.platform.infrastructure.export.demo;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields.*;

/** Complete owned mutation value. Identity, scope, revisions and authority never come from its JSON. */
final class NativeDemoUsageDefinition {
    private static final List<String> ORDERED_FIELDS = FIELDS.stream().sorted().toList();
    private final Map<String,Object> values;
    NativeDemoUsageDefinition(Map<String,Object> supplied){
        Objects.requireNonNull(supplied);if(!supplied.keySet().equals(FIELDS))throw new IllegalArgumentException("Complete exact demo definition fields required");
        var result=new LinkedHashMap<String,Object>();for(String name:ORDERED_FIELDS){
            Object raw=supplied.get(name);Object value=raw;
            if(raw!=null){
                if(TEXT.containsKey(name)){if(!(raw instanceof String text)||text.length()>TEXT.get(name))throw invalid(name);value=text;}
                else if(DECIMAL.contains(name)){if(!(raw instanceof Number number)||number instanceof Double d&&!Double.isFinite(d)||number instanceof Float f&&!Float.isFinite(f))throw invalid(name);var decimal=new BigDecimal(number.toString());int precision=switch(name){case "unitPrice"->12;case "amount"->14;case "taxRate","discountPercentage"->5;default->18;};int scale=name.equals("discountPercentage")?2:4;var normalized=decimal.stripTrailingZeros();if(Math.max(0,normalized.scale())>scale||Math.max(0,normalized.precision()-normalized.scale())>precision-scale)throw invalid(name);value=normalized;}
                else if(DATES.contains(name)){if(!(raw instanceof String text))throw invalid(name);value=LocalDate.parse(text);if(!value.toString().equals(text))throw invalid(name);}
                else if(TIMES.contains(name)){if(!(raw instanceof String text))throw invalid(name);value=LocalTime.parse(text);}
                else if(name.equals("billable")){if(!(raw instanceof Boolean))throw invalid(name);}
                else if(name.equals("departmentId")){if(!(raw instanceof String text)||!text.matches("[1-9][0-9]*")||Long.parseLong(text)<1)throw invalid(name);value=text;}
                else if(name.equals("qualityScore")){
                    if (!(raw instanceof Integer || raw instanceof Long || raw instanceof java.math.BigInteger || raw instanceof BigDecimal)) throw invalid(name);
                    try { value = (int) new BigDecimal(raw.toString()).byteValueExact(); }
                    catch (ArithmeticException invalidNumber) { throw invalid(name); }
                }
                else if(JSON.contains(name)){value=freezeJson(raw,0,new int[]{0});}
            }
            result.put(name,value);
        }
        for(String required:List.of("usageDate","productCode","productName","planTier","unit","usageQty","unitPrice","amount","currency","billable","status"))if(result.get(required)==null||result.get(required) instanceof String text&&text.isBlank())throw invalid(required);
        if(result.get("startDate") instanceof LocalDate start&&result.get("endDate") instanceof LocalDate end&&end.isBefore(start))throw invalid("endDate");
        values=Collections.unmodifiableMap(result);
    }
    Map<String,Object> values(){return values;}
    static Set<String> fields(){return FIELDS;}
    static String column(String field){if(!FIELDS.contains(field))throw invalid(field);return field.equals("billable")?"is_billable":field.replaceAll("([a-z0-9])([A-Z])","$1_$2").toLowerCase(Locale.ROOT);}
    private static Object freezeJson(Object value,int depth,int[] budget){
        if(depth>12||++budget[0]>4096)throw new IllegalArgumentException("Bounded demo JSON required");
        if(value==null||value instanceof Boolean)return value;
        if(value instanceof String text){if(text.length()>16384)throw invalid("JSON");return text;}
        if(value instanceof Number number){BigDecimal decimal=new BigDecimal(number.toString());if(decimal.precision()>30||Math.max(0,decimal.scale())>10)throw invalid("JSON");return decimal.stripTrailingZeros();}
        if(value instanceof List<?> list){var items=new ArrayList<Object>();for(Object item:list)items.add(freezeJson(item,depth+1,budget));return Collections.unmodifiableList(items);}
        if(value instanceof Map<?,?> map){var items=new TreeMap<String,Object>();for(var item:map.entrySet()){if(!(item.getKey() instanceof String key)||key.length()>128||items.put(key,freezeJson(item.getValue(),depth+1,budget))!=null)throw invalid("JSON");}return Collections.unmodifiableMap(items);}
        throw invalid("JSON");
    }
    private static IllegalArgumentException invalid(String field){return new IllegalArgumentException("Typed owned demo field required: "+field);}
}
