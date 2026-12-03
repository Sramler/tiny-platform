package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.math.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import tools.jackson.databind.ObjectMapper;

/** Canonical bounded native command documents survive MySQL JSON formatting changes. */
final class NativeExportDocuments {
    private final ObjectMapper mapper;
    ObjectMapper mapper(){return mapper;}
    @SuppressWarnings("unchecked") Map<String,Object> object(String document){Object value=decode(document);if(!(value instanceof Map<?,?> map))throw new IllegalStateException("Native immutable object document required");return (Map<String,Object>)map;}
    NativeExportDocuments(ObjectMapper ignored){
        this.mapper=tools.jackson.databind.json.JsonMapper.builder(tools.jackson.core.json.JsonFactory.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(tools.jackson.core.StreamReadConstraints.builder().maxNestingDepth(32).maxStringLength(65536).maxNumberLength(128).build()).build())
            .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    }
    String encode(Object document){return mapper.writeValueAsString(canonical(document,0,new int[]{0}));}
    Object decode(String document){if(document==null || document.getBytes(StandardCharsets.UTF_8).length>262144)throw new IllegalArgumentException("Native export document byte budget exceeded");return canonical(mapper.readValue(document,Object.class),0,new int[]{0});}
    String hash(Object document){byte[] bytes=encode(document).getBytes(StandardCharsets.UTF_8);if(bytes.length>262144)throw new IllegalArgumentException("Native export document byte budget exceeded");try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
    String documentHash(String document){return hash(decode(document));}
    Map<String,Object> request(NativeExportRequest request){
        var sheets=new ArrayList<Object>();for(var sheet:request.sheets()){
            var value=new LinkedHashMap<String,Object>();value.put("name",sheet.name());value.put("dataset",sheet.dataset());value.put("filters",sheet.filters());value.put("columns",sheet.columns().stream().map(this::column).toList());value.put("aggregate",sheet.aggregate());value.put("options",sheet.options());sheets.add(value);
        }
        return Map.of("fileName",request.fileName(),"pageSize",request.pageSize(),"sheets",List.copyOf(sheets));
    }
    @SuppressWarnings("unchecked") NativeExportRequest readRequest(String document){Object value=decode(document);if(!(value instanceof Map<?,?> map))throw new IllegalArgumentException("Native request object required");return NativeExportRequest.fromDocument((Map<String,Object>)map);}
    private Map<String,Object> column(NativeExportRequest.Column column){var map=new LinkedHashMap<String,Object>();map.put("title",column.title());map.put("field",column.field());map.put("children",column.children().stream().map(this::column).toList());map.put("metadata",column.metadata());return map;}
    private static Object canonical(Object value,int depth,int[] budget){
        if(depth>32 || ++budget[0]>8192)throw new IllegalArgumentException("Native export document structure budget exceeded");
        if(value==null || value instanceof Boolean)return value;
        if(value instanceof String text){if(text.length()>65536 || text.codePoints().anyMatch(cp->cp>=0xD800 && cp<=0xDFFF))throw new IllegalArgumentException("Native export document string budget exceeded");return text;}
        if(value instanceof Number number){BigDecimal decimal;try{decimal=new BigDecimal(number.toString()).stripTrailingZeros();}catch(NumberFormatException invalid){throw new IllegalArgumentException("Finite export document number required",invalid);}if(decimal.precision()>64 || Math.abs((long)decimal.scale())>64)throw new IllegalArgumentException("Native export number budget exceeded");return decimal;}
        if(value instanceof List<?> list){if(list.size()>2048)throw new IllegalArgumentException("Native export array budget exceeded");return list.stream().map(entry->canonical(entry,depth+1,budget)).toList();}
        if(value instanceof Map<?,?> map){if(map.size()>1024)throw new IllegalArgumentException("Native export object budget exceeded");var sorted=new TreeMap<String,Object>();map.forEach((key,entry)->{if(!(key instanceof String text) || text.isBlank() || text.length()>128)throw new IllegalArgumentException("Native export object key required");sorted.put(text,canonical(entry,depth+1,budget));});return Collections.unmodifiableMap(sorted);}
        throw new IllegalArgumentException("Native export JSON values required");
    }
}
