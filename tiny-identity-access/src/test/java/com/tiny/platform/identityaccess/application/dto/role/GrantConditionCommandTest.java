package com.tiny.platform.identityaccess.application.dto.role;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class GrantConditionCommandTest {
 @Test void fullExplicitConditionAndCanonicalRevisionRequired() {
  var id=UUID.randomUUID(); var raw=new HashMap<String,Object>(Map.of("commandId",id.toString(),"expectedRevision","ABSENT","conditionDocument","{\"kind\":\"constant\",\"value\":false}"));
  assertEquals(id,GrantConditionCommand.from(raw).commandId());
  var abbreviated=new HashMap<String,Object>(raw);abbreviated.put("commandId","1-1-1-1-1");assertThrows(IllegalArgumentException.class,()->GrantConditionCommand.from(abbreviated));
  raw.put("subjectId","7"); assertThrows(IllegalArgumentException.class,()->GrantConditionCommand.from(raw));
  assertThrows(IllegalArgumentException.class,()->new GrantConditionCommand(id,"00","{}"));
  assertThrows(IllegalArgumentException.class,()->new GrantConditionCommand(id,"ABSENT",""));
 }
 @Test void batchRequiresStringIdentitiesAndDisjointExplicitChanges() {
  var addition=Map.of("permissionId","9007199254740993","expectedRevision","ABSENT","conditionDocument","{}");
  var command=GrantConditionBatchCommand.from(Map.of("commandId",UUID.randomUUID().toString(),"additions",List.of(addition),"removePermissionIds",List.of("2")));
  assertEquals(9007199254740993L,command.additions().getFirst().permissionId());
  assertThrows(IllegalArgumentException.class,()->GrantConditionBatchCommand.from(Map.of("commandId",UUID.randomUUID().toString(),"additions",List.of(Map.of("permissionId",1,"expectedRevision","ABSENT","conditionDocument","{}")),"removePermissionIds",List.of())));
  assertThrows(IllegalArgumentException.class,()->new GrantConditionBatchCommand(UUID.randomUUID(),List.of(new GrantConditionBatchCommand.Addition(2,"ABSENT","{}")),List.of(2L)));
 }
 @Test void optionalCeilingsArePreservedAndNullCannotMeanClear() {
  var id=UUID.randomUUID().toString();var raw=new HashMap<String,Object>(Map.of("commandId",id,"expectedRevision","0","conditionDocument","{}","grantLimitsDocument","{\"mode\":\"BOUNDED\",\"limits\":[]}"));
  assertNotNull(GrantConditionCommand.from(raw).grantLimitsDocument());
  raw.put("grantLimitsDocument",null);assertThrows(IllegalArgumentException.class,()->GrantConditionCommand.from(raw));
  raw.remove("grantLimitsDocument");assertNull(GrantConditionCommand.from(raw).grantLimitsDocument());
 }
 @Test void explicitFieldRulesSurviveSingleAndAtomicBatchCommands() {
  String fields="{\"readable\":[\"name\"],\"writable\":[]}";
  var raw=new HashMap<String,Object>(Map.of("commandId",UUID.randomUUID().toString(),"expectedRevision","ABSENT","conditionDocument","{}","fieldRulesDocument",fields));
  assertEquals(fields,GrantConditionCommand.from(raw).fieldRulesDocument());
  var batch=GrantConditionBatchCommand.from(Map.of("commandId",UUID.randomUUID().toString(),"additions",List.of(Map.of("permissionId","7","expectedRevision","ABSENT","conditionDocument","{}","fieldRulesDocument",fields)),"removePermissionIds",List.of()));
  assertEquals(fields,batch.additions().getFirst().fieldRulesDocument());
  raw.put("fieldRulesDocument",null);assertThrows(IllegalArgumentException.class,()->GrantConditionCommand.from(raw));
 }
}
