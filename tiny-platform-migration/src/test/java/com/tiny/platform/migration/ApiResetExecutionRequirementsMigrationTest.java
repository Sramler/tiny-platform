package com.tiny.platform.migration;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class ApiResetExecutionRequirementsMigrationTest {
    @Test void addsOnlyExistingReadDeclarationAndVersionReceiptWithoutGrantWrites() {
        var jdbc=new Rows();ApiResetExecutionRequirementsMigration.migrate(jdbc);
        assertEquals(4,jdbc.writes.size());
        assertTrue(jdbc.writes.getFirst().startsWith("INSERT INTO api_endpoint_permission_requirement"));
        assertTrue(jdbc.writes.get(1).contains("requirements_revision=requirements_revision+1"));
        assertTrue(jdbc.writes.get(2).startsWith("INSERT INTO runtime_version_signal"));
        assertTrue(jdbc.writes.get(3).startsWith("INSERT INTO operation_configuration_migration_receipt"));
        assertTrue(jdbc.writes.stream().noneMatch(sql->sql.contains("role_permission")||sql.contains("role_navigation")||sql.contains("pbac_source")||sql.contains("UPDATE user")));
    }
    @Test void alteredRequirementsAndChangedOwnerClosureRejectBeforeTheFirstWrite() {
        var negated=new Rows();negated.negated=true;
        refused(negated,"Only the reviewed positive reset declaration");
        var changed=new Rows();changed.ownerHasRead=false;
        refused(changed,"Owner closure would change");
        var alternative=new Rows();alternative.ownerHasResetOnlyAlternative=true;
        refused(alternative,"Owner closure would change");
        var extra=new Rows();extra.extraApiRequirement=true;
        refused(extra,"Only the reviewed positive reset declaration");
        var crossScope=new Rows();crossScope.ownerScope="TENANT";
        refused(crossScope,"Exact platform owner required");
    }
    @Test void ambiguousEndpointOrExecutionMappingRejectBeforeTheFirstWrite() {
        var ambiguous=new Rows();ambiguous.ambiguous=true;
        refused(ambiguous,"Exact unique migration input required");
        var mapped=new Rows();mapped.mappingValid=false;
        refused(mapped,"Current read/reset operation mapping required");
    }
    @Test void exactPlanNeverReinterpretsAlternativeGroupsOrExtraHistoricalConditions() {
        var good=Rows.requirement(21928,ApiResetExecutionRequirementsMigration.RESET,false);
        assertTrue(ApiResetExecutionRequirementsMigration.exactReset(List.of(good),21928));
        var alternative=new HashMap<>(good);alternative.put("requirement_group",1);
        assertFalse(ApiResetExecutionRequirementsMigration.exactReset(List.of(alternative),21928));
        assertFalse(ApiResetExecutionRequirementsMigration.exactReset(List.of(good,Rows.requirement(21927,ApiResetExecutionRequirementsMigration.READ,false)),21928));
    }
    @Test void onlyExplicitFalseOrZeroCanBeConverted() {
        for(Object invalid:Arrays.asList(null,2,-1,"false","0",Boolean.TRUE)) {
            var row=Rows.requirement(21928,ApiResetExecutionRequirementsMigration.RESET,false);row.put("negated",invalid);
            assertFalse(ApiResetExecutionRequirementsMigration.exactReset(List.of(row),21928),"Unexpected boolean value: "+invalid);
        }
        var row=Rows.requirement(21928,ApiResetExecutionRequirementsMigration.RESET,false);row.put("negated",0L);
        assertTrue(ApiResetExecutionRequirementsMigration.exactReset(List.of(row),21928));
    }
    private static void refused(Rows jdbc,String reason) {
        var failure=assertThrows(IllegalStateException.class,()->ApiResetExecutionRequirementsMigration.migrate(jdbc));
        assertTrue(failure.getMessage().contains(reason),failure.getMessage());
        assertTrue(jdbc.writes.isEmpty());
    }
    private static final class Rows extends JdbcTemplate {
        final List<String> writes=new ArrayList<>();boolean negated,ambiguous,ownerHasRead=true,mappingValid=true,ownerHasResetOnlyAlternative,extraApiRequirement;
        String ownerScope="PLATFORM";
        static Map<String,Object> requirement(long id,String action,boolean negated) {
            var result=new HashMap<String,Object>();result.put("id",id);result.put("tenant_id",null);result.put("requirement_group",0);result.put("sort_order",0);result.put("permission_id",id);result.put("permission_code",action);result.put("negated",negated);return result;
        }
        @Override public List<Map<String,Object>> queryForList(String sql){return queryForList(sql,new Object[0]);}
        @Override public List<Map<String,Object>> queryForList(String sql,Object... args) {
            if(sql.startsWith("SELECT epoch"))return List.of(Map.of("epoch",17L));
            if(sql.startsWith("SELECT revision,digest"))return List.of(Map.of("revision",5L,"digest","f".repeat(64)));
            if(sql.startsWith("SELECT * FROM api_endpoint")){
                var row=Map.<String,Object>of("id",22004L,"requirements_revision",2L,"enabled",true);
                return ambiguous?List.of(row,row):List.of(row);
            }
            if(sql.startsWith("SELECT id,platform_execution_point"))return List.of(Map.of("id",61L,"platform_execution_point","identity.global.password.reset"));
            if(sql.startsWith("SELECT id FROM permission"))return List.of(Map.of("id",ApiResetExecutionRequirementsMigration.READ.equals(args[0])?21927L:21928L));
            if(sql.contains("FROM api_endpoint_permission_requirement"))return extraApiRequirement?List.of(requirement(21928,ApiResetExecutionRequirementsMigration.RESET,negated),requirement(21927,ApiResetExecutionRequirementsMigration.READ,false)):List.of(requirement(21928,ApiResetExecutionRequirementsMigration.RESET,negated));
            if(sql.startsWith("SELECT DISTINCT o.* FROM menu "))return List.of();
            if(sql.startsWith("SELECT DISTINCT o.* FROM ui_action "))return List.of(Map.of("id",5809L,"resource_level",ownerScope));
            if(sql.contains("FROM ui_action_permission_requirement")) {
                var result=new ArrayList<Map<String,Object>>();result.add(requirement(21928,ApiResetExecutionRequirementsMigration.RESET,false));
                if(ownerHasRead)result.add(requirement(21927,ApiResetExecutionRequirementsMigration.READ,false));
                if(ownerHasResetOnlyAlternative){var alternate=requirement(21928,ApiResetExecutionRequirementsMigration.RESET,false);alternate.put("requirement_group",1);result.add(alternate);}
                return result;
            }
            throw new AssertionError("Unexpected query: "+sql);
        }
        @Override public <T>T queryForObject(String sql,Class<T> type,Object... args){return type.cast(sql.contains("operation_execution_binding")&&mappingValid?1L:0L);}
        @Override public Map<String,Object> queryForMap(String sql){assertTrue(sql.startsWith("SELECT DATABASE()"));return Map.of("databaseName","test-fixture","serverUuid","test-fixture");}
        @Override public int update(String sql,Object... args){writes.add(sql);return 1;}
    }
}
