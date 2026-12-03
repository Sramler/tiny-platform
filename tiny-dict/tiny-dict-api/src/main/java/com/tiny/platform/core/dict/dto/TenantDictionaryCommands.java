package com.tiny.platform.core.dict.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.util.List;

/** Tenant commands exclude server identity, owner, builtin flags, and arbitrary attributes. */
public final class TenantDictionaryCommands {
    private TenantDictionaryCommands() {}
    public record Type(String dictCode,String dictName,String description,Long categoryId,Boolean enabled,Integer sortOrder) {
        public Type {
            text(dictCode,64,true);text(dictName,128,true);text(description,255,false);
            if(!dictCode.matches("[A-Z_][A-Z0-9_]*"))throw new IllegalArgumentException("Invalid dictionary code");
            if(categoryId!=null&&categoryId<=0)throw new IllegalArgumentException("Positive category required");
            if(enabled==null||sortOrder==null||sortOrder<0||sortOrder>9999)throw new IllegalArgumentException("Explicit enabled and bounded sort required");
        }
        @JsonCreator public static Type json(@JsonProperty("dictCode")Object code,@JsonProperty("dictName")Object name,
                @JsonProperty("description")Object description,@JsonProperty("categoryId")Object category,
                @JsonProperty("enabled")Object enabled,@JsonProperty("sortOrder")Object sort) {
            return new Type(string(code),string(name),string(description),integer(category),flag(enabled),sort(sort));
        }
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Item(Long dictTypeId,String value,String label,String description,Boolean enabled,Integer sortOrder) {
        public Item {
            if(dictTypeId==null||dictTypeId<=0)throw new IllegalArgumentException("Positive type required");
            text(value,64,true);text(label,128,true);text(description,255,false);
            if(enabled==null||sortOrder==null||sortOrder<0||sortOrder>9999)throw new IllegalArgumentException("Explicit enabled and bounded sort required");
        }
        @JsonCreator public static Item json(@JsonProperty("dictTypeId")Object type,@JsonProperty("value")Object value,
                @JsonProperty("label")Object label,@JsonProperty("description")Object description,
                @JsonProperty("enabled")Object enabled,@JsonProperty("sortOrder")Object sort) {
            return new Item(integer(type),string(value),string(label),string(description),flag(enabled),sort(sort));
        }
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Batch(List<?> ids) {
        public Batch {
            if(ids==null||ids.isEmpty()||ids.size()>100)throw new IllegalArgumentException("1..100 IDs required");
            var parsed=ids.stream().map(TenantDictionaryCommands::integer).toList();
            if(parsed.stream().anyMatch(id->id==null||id<=0)||parsed.stream().distinct().count()!=parsed.size())throw new IllegalArgumentException("Distinct positive IDs required");
            ids=parsed.stream().sorted().toList();
        }
        public List<Long> values(){return ids.stream().map(id->(Long)id).toList();}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record OverlayCreate(Long baselineItemId,String label) {
        public OverlayCreate {if(baselineItemId==null||baselineItemId<=0)throw new IllegalArgumentException("Positive baseline required");text(label,128,true);}
        @JsonCreator public static OverlayCreate json(@JsonProperty("baselineItemId")Object id,@JsonProperty("label")Object label){return new OverlayCreate(integer(id),string(label));}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record OverlayUpdate(String label) {
        public OverlayUpdate {text(label,128,true);}
        @JsonCreator public static OverlayUpdate json(@JsonProperty("label")Object label){return new OverlayUpdate(string(label));}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    private static void text(String value,int max,boolean required){if(value==null){if(required)throw new IllegalArgumentException("Required text missing");return;}if(value.length()>max||(required&&value.isBlank())||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value))throw new IllegalArgumentException("Invalid dictionary text");}
    private static String string(Object value){if(value==null)return null;if(value instanceof String s)return s;throw new IllegalArgumentException("JSON string required");}
    private static Boolean flag(Object value){if(value instanceof Boolean b)return b;throw new IllegalArgumentException("Explicit JSON boolean required");}
    private static Long integer(Object value){if(value==null)return null;if(!(value instanceof Number number))throw new IllegalArgumentException("JSON integer required");try{return new BigDecimal(number.toString()).longValueExact();}catch(ArithmeticException|NumberFormatException invalid){throw new IllegalArgumentException("Integer required",invalid);}}
    private static Integer sort(Object value){Long number=integer(value);if(number==null||number<0||number>9999)throw new IllegalArgumentException("Explicit sort 0..9999 required");return number.intValue();}
    private static void reject(){throw new IllegalArgumentException("Unsupported tenant dictionary attribute");}
}
