package com.tiny.platform.boot;

import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class TenantMembershipPresentationMigrationTest {
    @Test void everyGestureUsesOnlyItsOwnSameTenantActionAndCompleteHttpVariants() throws Exception {
        var mapper=JsonMapper.builder().build();
        var root=Path.of("../docs/acceptance/authorization-product-review-20261105/all-actions");
        var source=mapper.readTree(Files.readString(root.resolve("snapshot.json")));
        var plan=mapper.readTree(Files.readString(root.resolve("499-registration-plan.json")));
        assertEquals(20,plan.size());int added=0;
        for(var item:plan){
            if(!item.path("existing").asBoolean())added++;
            String action=item.path("action").asText(); int tenant=item.path("tenant").asInt();
            assertEquals(action.endsWith(":list")?1:2,item.path("apiIds").size());
            for(var apiId:item.path("apiIds")){
                var api=new ArrayList<tools.jackson.databind.JsonNode>();var requirements=new ArrayList<tools.jackson.databind.JsonNode>();
                for(var row:source){
                    if(row.path("type").asText().equals("api")&&row.path("id").asInt()==apiId.asInt())api.add(row);
                    if(row.path("type").asText().equals("req")&&row.path("kind").asText().equals("API")&&row.path("owner").asInt()==apiId.asInt())requirements.add(row);
                }
                assertEquals(1,api.size());assertEquals("TENANT",api.getFirst().path("scope").asText());assertEquals(tenant,api.getFirst().path("tenant").asInt());
                assertEquals(1,requirements.size());assertEquals(item.path("permissionId").asInt(),requirements.getFirst().path("permission").asInt());assertEquals(0,requirements.getFirst().path("negated").asInt());
            }
        }
        assertEquals(19,added);
        var migration=mapper.readTree(Files.readString(Path.of("src/main/resources/db/changelog/499-tenant-membership-presentation.yaml"))).path("databaseChangeLog").get(0).path("changeSet");
        String sql=migration.path("changes").get(0).path("sql").path("sql").asText();
        for(String forbidden:List.of("INSERT INTO menu(","role_navigation_grant","role_permission","UPDATE user","INSERT INTO permission("))assertFalse(sql.contains(forbidden));
        assertTrue(sql.contains("version_seq=version_seq+1"));assertEquals("HALT",migration.path("preConditions").get(0).path("onFail").asText());
    }
    @Test void everyCapturedPageHasExactEnabledSameTenantRootPrecondition() throws Exception {
        var mapper=JsonMapper.builder().build();
        var snapshot=mapper.readTree(Files.readString(Path.of("../docs/acceptance/authorization-product-review-20261105/all-actions/snapshot.json")));
        var migration=mapper.readTree(Files.readString(Path.of("src/main/resources/db/changelog/499-tenant-membership-presentation.yaml"))).path("databaseChangeLog").get(0).path("changeSet");
        var checks=new HashSet<String>();for(var pre:migration.path("preConditions"))if(pre.has("sqlCheck"))checks.add(pre.path("sqlCheck").path("sql").asText());
        for(var pair:Map.of(1,2,3,4531,5,4532,6,4533,7,4534).entrySet()){
            var roots=new ArrayList<tools.jackson.databind.JsonNode>();
            for(var row:snapshot)if(row.path("type").asText().equals("menu")&&row.path("id").asInt()==pair.getValue())roots.add(row);
            assertEquals(1,roots.size());var root=roots.getFirst();assertTrue(root.path("parent").isNull());assertEquals(pair.getKey().intValue(),root.path("tenant").asInt());assertEquals(0,root.path("kind").asInt());
            assertTrue(checks.contains("SELECT COUNT(*) FROM menu WHERE id="+pair.getValue()+" AND tenant_id="+pair.getKey()+" AND resource_level='TENANT' AND path='/system' AND type=0 AND enabled=TRUE AND parent_id IS NULL"));
        }
    }

}
