package com.tiny.platform.application.idempotent.pbac;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import java.util.List;
import tools.jackson.databind.annotation.JsonDeserialize;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;

/** Write contracts exclude server IDs, timestamps and legacy aliases. */
public final class IdempotentConsoleCommands {
    private IdempotentConsoleCommands() {}
    public enum Kind {
        RULE("rule"), RECORD("record"), BLACKLIST("blacklist");
        private final String key;
        Kind(String key) { this.key = key; }
        public String key() { return key; }
        public String resource() { return "idempotent-" + key; }
        public String point(String verb) { return "idempotent-console." + key + "." + verb; }
        public String action(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry registry, String verb) {
            return registry.requireExecutionPoint(point(verb)).action();
        }
    }

    public record Rule(@JsonDeserialize(using=Text.class) String scope,@JsonDeserialize(using=Text.class) String scene,@JsonDeserialize(using=Text.class) String bizCode,@JsonDeserialize(using=Flag.class) Boolean enabled,@JsonDeserialize(using=IntegerValue.class) Integer ttlSeconds) {
        public Rule {
            text(scope,256,true);text(scene,64,false);text(bizCode,64,false);
            if(enabled==null||ttlSeconds!=null&&ttlSeconds<1)throw new IllegalArgumentException("Explicit enabled and positive TTL required");
        }
        @JsonAnySetter public void unknown(String name,Object value){reject();}
    }
    public record Blacklist(@JsonDeserialize(using=Text.class) String keyPattern,@JsonDeserialize(using=Text.class) String reason) {
        public Blacklist {text(keyPattern,512,true);text(reason,256,false);}
        @JsonAnySetter public void unknown(String name,Object value){reject();}
    }
    public record Retry(@JsonDeserialize(using=Text.class) String key) {
        public Retry {text(key,512,true);}
        @JsonAnySetter public void unknown(String name,Object value){reject();}
    }
    public record Batch(List<?> ids) {
        public Batch {
            if(ids==null||ids.isEmpty()||ids.size()>100)throw new IllegalArgumentException("1..100 IDs required");
            var parsed=ids.stream().map(value->{
                if(!(value instanceof Number number))throw new IllegalArgumentException("Numeric ID required");
                try {long id=new java.math.BigDecimal(number.toString()).longValueExact();if(id<=0)throw new IllegalArgumentException("Positive ID required");return id;}
                catch(ArithmeticException|NumberFormatException invalid){throw new IllegalArgumentException("Integer ID required",invalid);}
            }).toList();
            if(parsed.stream().distinct().count()!=parsed.size())throw new IllegalArgumentException("Distinct IDs required");
            ids=parsed.stream().sorted().toList();
        }
        public List<Long> values(){return ids.stream().map(value->(Long)value).toList();}

        @JsonAnySetter public void unknown(String name,Object value){reject();}
    }
    public static final class Text extends ValueDeserializer<String> {
        @Override public String deserialize(JsonParser parser,DeserializationContext context) {
            if(parser.currentToken()!=JsonToken.VALUE_STRING)throw new IllegalArgumentException("JSON string required");return parser.getString();
        }
    }
    public static final class Flag extends ValueDeserializer<Boolean> {
        @Override public Boolean deserialize(JsonParser parser,DeserializationContext context) {
            if(parser.currentToken()!=JsonToken.VALUE_TRUE&&parser.currentToken()!=JsonToken.VALUE_FALSE)throw new IllegalArgumentException("JSON boolean required");return parser.getBooleanValue();
        }
    }
    public static final class IntegerValue extends ValueDeserializer<Integer> {
        @Override public Integer deserialize(JsonParser parser,DeserializationContext context) {
            if(parser.currentToken()!=JsonToken.VALUE_NUMBER_INT)throw new IllegalArgumentException("JSON integer required");return parser.getIntValue();
        }
    }
    private static void reject(){throw new IllegalArgumentException("Unsupported idempotent command attribute");}
    private static void text(String value,int max,boolean required) {
        if(value==null){if(required)throw new IllegalArgumentException("Required text missing");return;}
        if(value.isBlank()||value.length()>max||!java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(value))throw new IllegalArgumentException("Invalid command text");
    }
}
