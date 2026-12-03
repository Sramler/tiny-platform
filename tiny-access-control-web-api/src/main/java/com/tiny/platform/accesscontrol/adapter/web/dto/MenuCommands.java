package com.tiny.platform.accesscontrol.adapter.web.dto;
import com.fasterxml.jackson.annotation.*;
import com.tiny.platform.accesscontrol.domain.model.ResourceIdentifier;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** Resource attributes only; business requirements use their independently authorized command. No carrier identity or owner is writable. */
public final class MenuCommands {
    private MenuCommands() {}
    public record Definition(String name,String title,String url,String icon,boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,boolean enabled,String presentation,
            String contentSource,Long contentPageId,Long expectedContentPageId) {
        public Definition(String name,String title,String url,String icon,boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,boolean enabled,String presentation) {
            this(name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,type,parentId,enabled,presentation,null,null,null);
        }
        public Definition(String name,String title,String url,String icon,boolean showIcon,int sort,String component,String redirect,boolean hidden,boolean keepAlive,int type,Long parentId,boolean enabled) { this(name,title,url,icon,showIcon,sort,component,redirect,hidden,keepAlive,type,parentId,enabled,"PAGE"); }
        public Definition {
            presentation=Objects.requireNonNullElse(presentation,"PAGE");
            if(!Set.of("PAGE","TAB").contains(presentation)||"TAB".equals(presentation)&&(type!=1||parentId==null))throw new IllegalArgumentException("Route tab requires a parent page");
            if(contentSource==null) {
                if(contentPageId!=null||expectedContentPageId!=null)throw new IllegalArgumentException("Explicit content source required");
            } else {
                if(!Set.of("OWN","PAGE").contains(contentSource)||("PAGE".equals(contentSource)!=(contentPageId!=null))
                    ||contentPageId!=null&&contentPageId<=0||expectedContentPageId!=null&&expectedContentPageId<=0)
                    throw new IllegalArgumentException("Invalid page content reference");
                if(contentPageId!=null&&(!"TAB".equals(presentation)||!Objects.toString(component,"").isEmpty()||!Objects.toString(redirect,"").isEmpty()))
                    throw new IllegalArgumentException("A page reference requires a route tab without an overriding component or redirect");
            }
            ResourceIdentifier.require(name);text(title,100,true);text(url,200,true);text(icon,200,false);text(component,200,false);text(redirect,200,false);
            if(type!=0&&type!=1||sort<0||sort>9999||parentId!=null&&parentId<=0)throw new IllegalArgumentException("Invalid menu definition");
            if(!url.startsWith("/")||url.startsWith("//")||url.contains("?")||url.contains("#")||url.contains("\\")||url.codePoints().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Local menu path required");
        }
        @JsonCreator public static Definition json(@JsonProperty("name")Object name,@JsonProperty("title")Object title,@JsonProperty("url")Object url,@JsonProperty("icon")Object icon,@JsonProperty("showIcon")Object showIcon,@JsonProperty("sort")Object sort,@JsonProperty("component")Object component,@JsonProperty("redirect")Object redirect,@JsonProperty("hidden")Object hidden,@JsonProperty("keepAlive")Object keepAlive,@JsonProperty("type")Object type,@JsonProperty("parentId")Object parentId,@JsonProperty("enabled")Object enabled,@JsonProperty("presentation")Object presentation,
                @JsonProperty("contentSource")Object contentSource,@JsonProperty("contentPageId")Object contentPageId,
                @JsonProperty("expectedContentPageId")Object expectedContentPageId) {
            return new Definition(string(name),string(title),string(url),string(icon),flag(showIcon),Math.toIntExact(number(sort)),string(component),string(redirect),flag(hidden),flag(keepAlive),Math.toIntExact(number(type)),parentId==null?null:number(parentId),flag(enabled),string(presentation),string(contentSource),contentPageId==null?null:number(contentPageId),expectedContentPageId==null?null:number(expectedContentPageId));
        }
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Mutation(Definition definition) {
        public Mutation {Objects.requireNonNull(definition,"Explicit definition required");}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Sort(int sort) {
        public Sort {if(sort<0||sort>9999)throw new IllegalArgumentException("Sort 0..9999 required");}
        @JsonCreator public static Sort json(@JsonProperty("sort")Object sort){return new Sort(Math.toIntExact(number(sort)));}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    public record Batch(List<?> ids) {
        public Batch {if(ids==null||ids.isEmpty()||ids.size()>100)throw new IllegalArgumentException("1..100 menu IDs required");var parsed=ids.stream().map(MenuCommands::number).toList();if(parsed.stream().anyMatch(id->id<=0)||parsed.stream().distinct().count()!=parsed.size())throw new IllegalArgumentException("Distinct positive menu IDs required");ids=parsed.stream().sorted().toList();}
        public List<Long> values(){return ids.stream().map(id->(Long)id).toList();}
        @JsonAnySetter public void unknown(String key,Object value){reject();}
    }
    private static void text(String value,int max,boolean required){if(value==null){if(required)throw new IllegalArgumentException("Required menu text missing");return;}if(value.getBytes(StandardCharsets.UTF_8).length>max||!StandardCharsets.UTF_8.newEncoder().canEncode(value)||required&&value.isBlank())throw new IllegalArgumentException("Invalid menu text");}
    private static String string(Object value){if(value==null)return null;if(value instanceof String s)return s;throw new IllegalArgumentException("JSON string required");}
    private static boolean flag(Object value){if(value instanceof Boolean b)return b;throw new IllegalArgumentException("Explicit boolean required");}
    private static long number(Object value){if(!(value instanceof Number n))throw new IllegalArgumentException("Explicit integer required");try{return new BigDecimal(n.toString()).longValueExact();}catch(ArithmeticException|NumberFormatException invalid){throw new IllegalArgumentException("Exact integer required",invalid);}}
    private static void reject(){throw new IllegalArgumentException("Unsupported menu attribute");}
}
