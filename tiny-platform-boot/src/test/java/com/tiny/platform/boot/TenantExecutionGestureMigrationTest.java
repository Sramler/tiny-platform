package com.tiny.platform.boot;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
class TenantExecutionGestureMigrationTest {
 @Test void registersThreeIndependentActionsWithoutChangingSharedCommandRulesOrRoleGrants()throws Exception{
  var root=JsonMapper.builder().build().readTree(Files.readString(Path.of("src/main/resources/db/changelog/504-tenant-execution-control-gestures.yaml"))).path("databaseChangeLog").get(0).path("changeSet");
  String sql=root.path("changes").get(0).path("sql").path("sql").asText();
  for(String action:new String[]{"pause","resume","terminate"})assertTrue(sql.contains("scheduling-execution-"+action));
  assertEquals(3,sql.split("INSERT INTO ui_action\\(",-1).length-1);
  assertEquals(3,sql.split("SELECT id,20591,'REQUIRED'",-1).length-1);
  assertEquals(3,sql.split("SELECT id,20597,'REQUIRED'",-1).length-1);
  for(String forbidden:new String[]{"role_permission","role_navigation_grant","UPDATE user","UPDATE api_endpoint","INSERT INTO api_endpoint","INSERT INTO permission"})assertFalse(sql.contains(forbidden));
  String checks=root.path("preConditions").toString();
  assertTrue(checks.contains("credential_admission='SCOPE_ONLY'"));assertTrue(checks.contains("api_endpoint_id=20597"));
  for(int group=0;group<3;group++)assertTrue(checks.contains("requirement_group="+group));
  for(String point:new String[]{"pause","resume","terminate"})assertTrue(checks.contains("tenant.scheduling.execution."+point));
  assertTrue(checks.contains("menu WHERE id=39"));assertTrue(checks.contains("tenant_id=1"));
 }
}
