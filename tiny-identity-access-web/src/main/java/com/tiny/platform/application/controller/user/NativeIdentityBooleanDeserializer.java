package com.tiny.platform.application.controller.user;
import tools.jackson.core.*;
import tools.jackson.databind.*;
/** Security flags and shared-material confirmation require explicit JSON booleans. */
public final class NativeIdentityBooleanDeserializer extends ValueDeserializer<Boolean>{
    @Override public Boolean deserialize(JsonParser parser,DeserializationContext context)throws JacksonException{
        if(parser.currentToken()==JsonToken.VALUE_TRUE)return true;
        if(parser.currentToken()==JsonToken.VALUE_FALSE)return false;
        return context.reportInputMismatch(Boolean.class,"Explicit native command boolean required");
    }
}
