package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.sql.Connection;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Records the already-executed read prerequisite; never changes grants, sources or account data. */
public final class ApiResetExecutionRequirementsMigration implements CustomTaskChange {
    static final String ID="509-api-reset-execution-requirements";
    static final String READ="platform:identity:password:read",RESET="platform:identity:password:reset";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Override public void execute(Database database)throws CustomChangeException {
        try {
            Connection connection=((JdbcConnection)database.getConnection()).getUnderlyingConnection();
            require(!connection.getAutoCommit(),"Transactional migration required");
            migrate(new JdbcTemplate(new SingleConnectionDataSource(connection,true)));
        }catch(Exception failure){throw new CustomChangeException("API reset prerequisite conversion refused; transaction must roll back",failure);}
    }
    static void migrate(JdbcTemplate jdbc) {
        var policy=one(jdbc.queryForList("SELECT epoch FROM pbac_policy_head WHERE id=1 FOR UPDATE"));
        var configuration=one(jdbc.queryForList("SELECT revision,digest FROM operation_configuration_head WHERE id=1 AND enabled=TRUE FOR UPDATE"));
        require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_configuration_migration_receipt WHERE migration_id=?",Long.class,ID)==0,"Migration receipt already exists");
        var endpoint=one(jdbc.queryForList("SELECT * FROM api_endpoint WHERE tenant_id IS NULL AND resource_level='PLATFORM' AND method='POST' AND BINARY uri_shape=BINARY '/platform/identities/{}/password-reset' FOR UPDATE"));
        require(flag(endpoint.get("enabled")),"Current reset endpoint required");long id=number(endpoint,"id"),revision=number(endpoint,"requirements_revision");
        var binding=one(jdbc.queryForList("SELECT id,platform_execution_point FROM api_resource_binding WHERE http_method='POST' AND scope='PLATFORM' AND BINARY REGEXP_REPLACE(route_template,'[{][^}]+[}]','{}')=BINARY '/platform/identities/{}/password-reset' FOR SHARE"));
        require("identity.global.password.reset".equals(binding.get("platform_execution_point")),"Exact reset execution point required");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM api_resource_execution WHERE binding_row_id=?",Long.class,binding.get("id"))==0,"Unexpected reset command branches");
        for(var expected:Map.of("identity.global.password.read",READ,"identity.global.password.reset",RESET).entrySet())
            require(jdbc.queryForObject("SELECT COUNT(*) FROM operation_execution_binding WHERE execution_point=? AND BINARY action=BINARY ? AND revision=?",Long.class,expected.getKey(),expected.getValue(),configuration.get("revision"))==1,"Current read/reset operation mapping required");
        var read=one(jdbc.queryForList("SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=TRUE AND BINARY permission_code=BINARY ? FOR SHARE",READ));
        var reset=one(jdbc.queryForList("SELECT id FROM permission WHERE tenant_id IS NULL AND enabled=TRUE AND BINARY permission_code=BINARY ? FOR SHARE",RESET));
        var before=jdbc.queryForList("SELECT r.*,p.permission_code FROM api_endpoint_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r.api_endpoint_id=? ORDER BY r.id FOR UPDATE",id);
        require(exactReset(before,number(reset,"id")),"Only the reviewed positive reset declaration may be converted");
        var owners=new ArrayList<Map<String,Object>>();
        for(String table:List.of("menu","ui_action")) {
            var references=jdbc.queryForList("SELECT DISTINCT o.* FROM "+table+" o JOIN "+table+"_api_dependency d ON d."+table+"_id=o.id WHERE d.api_endpoint_id=? ORDER BY o.id FOR UPDATE",id);
            for(var owner:references){
                require(owner.get("tenant_id")==null&&"PLATFORM".equals(owner.get("resource_level")),"Exact platform owner required");
                var requirements=jdbc.queryForList("SELECT r.*,p.permission_code FROM "+table+"_permission_requirement r JOIN permission p ON p.id=r.permission_id WHERE r."+table+"_id=? ORDER BY r.id FOR SHARE",owner.get("id"));
                require(ApiDependencySemanticsMigration.mandatoryPositiveActions(requirements).containsAll(Set.of(READ,RESET)),"Owner closure would change; explicit reviewed conversion required");
                owners.add(Map.of("kind",table,"owner",owner,"requirements",requirements));
            }
        }
        // All drift checks precede the first write; the existing owner already requires both actions.
        require(jdbc.update("INSERT INTO api_endpoint_permission_requirement(tenant_id,api_endpoint_id,requirement_group,sort_order,permission_id,negated) VALUES(NULL,?,0,?, ?,FALSE)",id,number(before.getFirst(),"sort_order")+1,read.get("id"))==1,"Read prerequisite insert failed");
        require(jdbc.update("UPDATE api_endpoint SET required_permission_id=NULL,requirements_revision=requirements_revision+1 WHERE id=? AND tenant_id IS NULL AND requirements_revision=?",id,revision)==1,"Requirements revision changed");
        jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',NULL,'PLATFORM',NULL,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",ID);
        var receipt=new LinkedHashMap<String,Object>();receipt.put("migration",ID);receipt.put("deployment",jdbc.queryForMap("SELECT DATABASE() databaseName,@@server_uuid serverUuid"));
        receipt.put("policyHead",policy);receipt.put("configurationHead",configuration);receipt.put("endpointBefore",endpoint);receipt.put("requirementsBefore",before);
        receipt.put("addedPermissionId",read.get("id"));receipt.put("addedAction",READ);receipt.put("requirementsRevision",revision+1);receipt.put("unchangedOwnerClosures",owners);
        String document=JSON.writeValueAsString(receipt);
        require(jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",ID,document,JdbcOperationConfiguration.sha(document))==1,"Migration receipt insert failed");
    }
    static boolean exactReset(List<Map<String,Object>> rows,long resetPermission) {
        return rows.size()==1&&rows.getFirst().get("tenant_id")==null&&number(rows.getFirst(),"permission_id")==resetPermission
            &&number(rows.getFirst(),"requirement_group")==0&&explicitFalse(rows.getFirst().get("negated"))&&RESET.equals(rows.getFirst().get("permission_code"));
    }
    private static Map<String,Object> one(List<Map<String,Object>> rows){require(rows.size()==1,"Exact unique migration input required");return rows.getFirst();}
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static boolean flag(Object value){return Boolean.TRUE.equals(value)||value instanceof Number number&&number.intValue()==1;}
    private static boolean explicitFalse(Object value){return Boolean.FALSE.equals(value)||value instanceof Number number&&number.longValue()==0;}
    private static void require(boolean value,String message){if(!value)throw new IllegalStateException(message);}
    @Override public String getConfirmationMessage(){return "Recorded existing API password-reset read prerequisite without changing grants";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
