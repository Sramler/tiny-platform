package com.tiny.platform.boot;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
class OptionalGestureDependencyMigrationTest {
 @Test void onlyVerifiedOptionalEdgesAreAddedWithoutAuthorizingRoles()throws Exception{
  var mapper=JsonMapper.builder().build();var migration=mapper.readTree(Files.readString(Path.of("src/main/resources/db/changelog/502-existing-optional-gesture-dependencies.yaml"))).path("databaseChangeLog").get(0).path("changeSet");
  String sql=migration.path("changes").get(0).path("sql").path("sql").asText();
  assertFalse(sql.contains("menu_api_dependency"));assertTrue(sql.contains("(9504,21666,'OPTIONAL_GESTURE')"));
  for(String forbidden:List.of("'REQUIRED'","role_permission","role_navigation_grant","UPDATE user","INSERT INTO menu(","INSERT INTO ui_action(","INSERT INTO permission("))assertFalse(sql.contains(forbidden));
  assertTrue(sql.contains("dependency_revision=dependency_revision+1"));assertTrue(sql.contains("version_domain='MENU_CONFIG'"));
  var checks=new HashSet<String>();for(var item:migration.path("preConditions"))if(item.has("sqlCheck"))checks.add(item.path("sqlCheck").path("sql").asText());
  assertTrue(checks.stream().anyMatch(s->s.contains("permission WHERE id=21304")&&s.contains("tenant_id=1")));
  assertTrue(checks.stream().anyMatch(s->s.contains("ui_action WHERE id=9504")&&s.contains("parent_menu_id=38")));
  assertTrue(checks.stream().anyMatch(s->s.contains("b.route_template='/sys/scheduling/chains/{chain}/versions/{version}/viewport'")&&s.contains("e.action='scheduling:chain-viewport:update'")));
  assertEquals("HALT",migration.path("preConditions").get(0).path("onFail").asText());
 }
 @Test void existingSnapshotShowsExactSameScopeEndpointsAndNoReplacedLinks()throws Exception{
  var mapper=JsonMapper.builder().build();var snapshot=mapper.readTree(Files.readString(Path.of("../docs/acceptance/authorization-product-review-20261105/all-actions/current-after-500/snapshot.json")));
  for(var entry:Map.of(21666,"TENANT").entrySet()){
   int found=0;for(var row:snapshot)if(row.path("type").asText().equals("api")&&row.path("id").asInt()==entry.getKey()){found++;assertEquals(entry.getValue(),row.path("scope").asText());assertEquals(1,row.path("enabled").asInt());}
   assertEquals(1,found);
  }
  assertTrue(Files.readString(Path.of("src/main/resources/db/changelog/db.changelog-master.yaml")).contains("502-existing-optional-gesture-dependencies.yaml"));
 }
}
