package com.tiny.platform.infrastructure.export.demo;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoCommandJsonTest {
 @Test void storedPreparationAndReplayKeepCompleteNullableDefinitionsWithoutChangingWebDefaults(){
  var web=JsonMapper.builder().changeDefaultPropertyInclusion(v->JsonInclude.Value.construct(JsonInclude.Include.NON_NULL,JsonInclude.Include.NON_NULL)).build();
  var source=new LinkedHashMap<String,Object>();for(String field:NativeDemoUsageDefinition.fields())source.put(field,null);
  source.putAll(Map.ofEntries(Map.entry("usageDate","2026-10-31"),Map.entry("productCode","RV20261031DEMOAUTH"),Map.entry("productName","RV"),Map.entry("planTier","TEST"),Map.entry("usageQty",1),Map.entry("unit","次"),Map.entry("unitPrice",1),Map.entry("amount",1),Map.entry("currency","CNY"),Map.entry("billable",false),Map.entry("status","UNBILLED")));
  var definition=JdbcNativeDemoUsageRows.serial(new NativeDemoUsageDefinition(source).values());var document=Map.of("definition",definition);
  var command=NativeDemoCommandJson.preservingFields(web);
  var stored=command.readValue(command.writeValueAsString(document),Map.class);
  var restored=(Map<String,Object>)stored.get("definition");assertEquals(definition.keySet(),restored.keySet());assertTrue(restored.containsKey("taxRate"));assertNull(restored.get("taxRate"));assertDoesNotThrow(()->new NativeDemoUsageDefinition(restored));
  var receipt=new LinkedHashMap<String,Object>();receipt.put("before",definition);receipt.put("after",null);
  var replay=command.readValue(command.writeValueAsString(receipt),Map.class);assertTrue(replay.containsKey("after"));assertDoesNotThrow(()->new NativeDemoUsageDefinition((Map<String,Object>)replay.get("before")));
  assertFalse(web.readValue(web.writeValueAsString(document),Map.class).toString().contains("taxRate"));
 }
}
