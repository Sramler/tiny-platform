package com.tiny.platform.core.dict.pbac;
import com.tiny.platform.core.dict.dto.PlatformDictionaryCommands;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
class PlatformDictionaryCommandsTest {
    private final JsonMapper mapper=JsonMapper.builder().build();
    @Test void explicitTypedCommandsAndSortedBatch(){
        var type=mapper.readValue("{\"dictCode\":\"BUSINESS\",\"dictName\":\"Business\",\"enabled\":true,\"sortOrder\":0}",PlatformDictionaryCommands.Type.class);
        assertEquals("BUSINESS",type.dictCode());assertNull(type.categoryId());
        var item=mapper.readValue("{\"dictTypeId\":2,\"value\":\"v\",\"label\":\"label\",\"enabled\":false,\"sortOrder\":1}",PlatformDictionaryCommands.Item.class);
        assertEquals(2L,item.dictTypeId());assertFalse(item.enabled());
        assertEquals(java.util.List.of(1L,3L),mapper.readValue("{\"ids\":[3,1]}",PlatformDictionaryCommands.Batch.class).values());
    }
    @Test void serverFieldsCoercionAndMalformedBatchesAreRejected(){
        String base="{\"dictCode\":\"BUSINESS\",\"dictName\":\"Business\",\"enabled\":true,\"sortOrder\":0";
        for(String field:java.util.List.of("id","tenantId","recordTenantId","isBuiltin","builtinLocked","extAttrs"))assertThrows(RuntimeException.class,()->mapper.readValue(base+",\""+field+"\":1}",PlatformDictionaryCommands.Type.class),field);
        for(String json:java.util.List.of(base.replace("true","\"true\"")+"}",base.replace("\"sortOrder\":0","\"sortOrder\":\"0\"")+"}",base.replace("\"sortOrder\":0","\"sortOrder\":0.5")+"}",base.replace("\"dictName\":\"Business\"","\"dictName\":123")+"}"))assertThrows(RuntimeException.class,()->mapper.readValue(json,PlatformDictionaryCommands.Type.class));
        for(String json:java.util.List.of("{\"ids\":[1,1]}","{\"ids\":[0]}","{\"ids\":[\"1\"]}","{\"ids\":[1.5]}","{\"ids\":[null]}","{\"ids\":[]}","{\"ids\":[1],\"tenantId\":2}"))assertThrows(RuntimeException.class,()->mapper.readValue(json,PlatformDictionaryCommands.Batch.class));
    }
}
