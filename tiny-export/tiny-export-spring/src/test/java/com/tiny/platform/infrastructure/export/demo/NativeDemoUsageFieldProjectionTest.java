package com.tiny.platform.infrastructure.export.demo;
import com.tiny.platform.accesscontrol.domain.pbac.FieldAccess;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageFields;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class NativeDemoUsageFieldProjectionTest {
 @Test void createCapabilitiesDoNotImplyReadAndDoNotDefaultRequiredFields(){
  var caps=NativeDemoUsageFields.createCapabilities();assertEquals(Set.of(),caps.readable());assertEquals(NativeDemoUsageFields.FIELDS,caps.writable());
  assertThrows(IllegalArgumentException.class,()->JdbcNativeDemoUsageRows.createDefinition(Map.of()));
  assertThrows(IllegalArgumentException.class,()->JdbcNativeDemoUsageRows.createDefinition(Map.of("tenantId","1")));
  var supplied=new LinkedHashMap<String,Object>();supplied.put("usageDate","2026-11-05");supplied.put("productCode","test");supplied.put("productName","test");supplied.put("planTier","test");supplied.put("unit","count");supplied.put("usageQty",1);supplied.put("unitPrice",1);supplied.put("amount",1);supplied.put("currency","CNY");supplied.put("billable",true);supplied.put("status","test");
  var definition=JdbcNativeDemoUsageRows.createDefinition(supplied);assertEquals(36,definition.values().size());assertNull(definition.values().get("apiKey"));assertNull(definition.values().get("metadata"));assertFalse(supplied.containsKey("apiKey"));
 }
 @Test void capabilitiesUseTheExactOwnedDefinitionAndExcludeIdentityFields(){
  assertEquals(36,NativeDemoUsageDefinition.fields().size());
  assertEquals(NativeDemoUsageDefinition.fields(),NativeDemoUsageFields.editCapabilities().writable());
  assertEquals(NativeDemoUsageDefinition.fields(),NativeDemoUsageFields.readCapabilities().readable());
  assertTrue(NativeDemoUsageFields.readCapabilities().writable().isEmpty());
  assertFalse(NativeDemoUsageFields.editCapabilities().fields().contains("tenantId"));
  assertFalse(NativeDemoUsageFields.editCapabilities().fields().contains("revision"));
 }
 @Test void hiddenFieldsAreOmittedAndUnsubmittedValuesRetained(){
  var access=new FieldAccess.Effective(Set.of("productName","description"),Set.of("description"));
  var row=new LinkedHashMap<String,Object>();row.put("productName","demo");row.put("description",null);row.put("apiKey","secret");row.put("metadata",Map.of("private","value"));
  var projected=access.project(row);assertEquals(Set.of("productName","description"),projected.keySet());assertTrue(projected.containsKey("description"));assertNull(projected.get("description"));
  var updated=access.merge(row,Map.of("description","changed"));assertEquals("secret",updated.get("apiKey"));assertEquals(row.get("metadata"),updated.get("metadata"));
  assertThrows(FieldAccess.Denied.class,()->access.merge(row,Map.of("apiKey","altered")));
  assertThrows(FieldAccess.Denied.class,()->access.merge(row,Map.of("apiKey","secret")));
  assertThrows(FieldAccess.Denied.class,()->access.merge(row,Map.of("metadata",Map.of("private","altered"))));
 }
 @Test void unchangedReadonlyValuesMayRoundTripButUnknownFieldsCannot(){
  var access=new FieldAccess.Effective(Set.of("productName"),Set.of());var before=Map.<String,Object>of("productName","same");
  assertEquals(before,access.merge(before,before));assertThrows(IllegalArgumentException.class,()->access.merge(before,Map.of("tenantId","2")));
 }
}
