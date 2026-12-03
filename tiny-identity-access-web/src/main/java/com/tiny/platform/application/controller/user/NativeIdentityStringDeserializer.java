package com.tiny.platform.application.controller.user;
import tools.jackson.core.*;
import tools.jackson.databind.*;
/** Native commands never coerce JSON numbers into IDs, generations, or credentials. */
public final class NativeIdentityStringDeserializer extends ValueDeserializer<String>{
    @Override public String deserialize(JsonParser parser,DeserializationContext context)throws JacksonException{
        if(parser.currentToken()!=JsonToken.VALUE_STRING)return context.reportInputMismatch(String.class,"Native command string required");
        return parser.getString();
    }
}
