package com.tiny.platform.accesscontrol.adapter.web.dto;

import com.fasterxml.jackson.annotation.*;
import com.tiny.platform.accesscontrol.domain.model.ResourceIdentifier;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Ownership, carrier kind, IDs and permission strings are never writable definition fields. */
public final class CarrierCommands {
    private CarrierCommands() {}
    public sealed interface Definition permits UiAction,ApiEndpoint {}
    public record UiAction(String name,String title,String actionKey,String pagePath,String presentationKind,Long parentMenuId,Long parentUiActionId,int sort,boolean enabled) implements Definition {
        public UiAction {ResourceIdentifier.require(name);text(title,100);ResourceIdentifier.require(actionKey);path(pagePath,false);if(!Set.of("TAB","UI_ACTION").contains(Objects.toString(presentationKind,""))||"TAB".equals(presentationKind)&&(parentMenuId==null||parentUiActionId!=null))throw new IllegalArgumentException("Tab requires its page and cannot have an action parent");if(parentMenuId==null||parentMenuId<=0||parentUiActionId!=null&&(parentUiActionId<=0||parentMenuId==null)||sort<0||sort>9999)throw new IllegalArgumentException("Invalid UI action definition");}
        @JsonCreator public static UiAction json(@JsonProperty("name")Object name,@JsonProperty("title")Object title,@JsonProperty("actionKey")Object key,@JsonProperty("pagePath")Object path,@JsonProperty("presentationKind")Object presentation,@JsonProperty("parentMenuId")Object parent,@JsonProperty("parentUiActionId")Object parentAction,@JsonProperty("sort")Object sort,@JsonProperty("enabled")Object enabled){return new UiAction(string(name),string(title),string(key),string(path),string(presentation),parent==null?null:number(parent),parentAction==null?null:number(parentAction),Math.toIntExact(number(sort)),flag(enabled));}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record ApiEndpoint(String name,String title,String uri,String method,boolean enabled) implements Definition {
        public ApiEndpoint {ResourceIdentifier.require(name);text(title,100);path(uri,true);if(!Set.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS").contains(method))throw new IllegalArgumentException("Canonical HTTP method required");}
        @JsonCreator public static ApiEndpoint json(@JsonProperty("name")Object name,@JsonProperty("title")Object title,@JsonProperty("uri")Object uri,@JsonProperty("method")Object method,@JsonProperty("enabled")Object enabled){return new ApiEndpoint(string(name),string(title),string(uri),string(method),flag(enabled));}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Batch(List<?> ids){
        public Batch{if(ids==null||ids.isEmpty()||ids.size()>100)throw new IllegalArgumentException("1..100 carrier IDs required");var parsed=ids.stream().map(CarrierCommands::number).toList();if(parsed.stream().anyMatch(id->id<=0)||parsed.stream().distinct().count()!=parsed.size())throw new IllegalArgumentException("Distinct positive carrier IDs required");ids=parsed.stream().sorted().toList();}
        public List<Long> values(){return ids.stream().map(id->(Long)id).toList();}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Query(String name,Boolean enabled,Integer limit,Integer offset,Long parentMenuId,String keyword,String method,
                        Long referenceSourceId,Long referenceTargetId){
        public Query(String name,Boolean enabled,Integer limit,Integer offset,Long parentMenuId){this(name,enabled,limit,offset,parentMenuId,null,null);}
        public Query(String name,Boolean enabled,Integer limit,Integer offset,Long parentMenuId,String keyword,String method){
            this(name,enabled,limit,offset,parentMenuId,keyword,method,null,null);
        }
        public Query {
            if (referenceSourceId != null && referenceTargetId != null)
                throw new IllegalArgumentException("Choose either referenceSourceId or referenceTargetId");
            if ((referenceSourceId != null && referenceSourceId <= 0) || (referenceTargetId != null && referenceTargetId <= 0))
                throw new IllegalArgumentException("Positive UI action reference ID required");
            if (parentMenuId != null && parentMenuId <= 0) throw new IllegalArgumentException("Positive page ID required");
            if (name != null) text(name,100);
            if (keyword != null) text(keyword,200);
            if (method != null && !Set.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS").contains(method))
                throw new IllegalArgumentException("Canonical HTTP method required");
            limit = limit == null ? 50 : limit;
            offset = offset == null ? 0 : offset;
            if (limit < 1 || limit > 200 || offset < 0 || offset > 10000)
                throw new IllegalArgumentException("Bounded carrier query required");
        }
    }
    /** Exact UI action name or associated permission code supplied by the list filter. */
    public static void requireUiActionIdentifierFilter(String value) { text(value,128); }
    private static void text(String value,int max){if(value==null||value.isBlank()||!value.equals(value.trim())||!StandardCharsets.UTF_8.newEncoder().canEncode(value)||value.getBytes(StandardCharsets.UTF_8).length>max||value.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Bounded canonical text required");}
    private static void path(String value,boolean template){text(value,200);if(!value.startsWith("/")||value.contains("//")||value.contains("\\")||value.contains("?")||value.contains("#")||value.contains("%")||value.contains("*")||value.contains("/../")||value.endsWith("/..")||value.contains("/./")||value.endsWith("/."))throw new IllegalArgumentException("Canonical local path required");
        for(String segment:value.split("/",-1))if(segment.contains("{")||segment.contains("}"))if(!template||!segment.matches("\\{[a-zA-Z][a-zA-Z0-9]*\\}"))throw new IllegalArgumentException("Canonical URI template required");}
    private static String string(Object value){if(value instanceof String text)return text;throw new IllegalArgumentException("Explicit string required");}
    private static boolean flag(Object value){if(value instanceof Boolean flag)return flag;throw new IllegalArgumentException("Explicit boolean required");}
    private static long number(Object value){if(!(value instanceof Number number))throw new IllegalArgumentException("Explicit integer required");try{return new BigDecimal(number.toString()).longValueExact();}catch(ArithmeticException|NumberFormatException failure){throw new IllegalArgumentException("Exact integer required",failure);}}
    private static void reject(){throw new IllegalArgumentException("Unsupported carrier attribute");}
}
