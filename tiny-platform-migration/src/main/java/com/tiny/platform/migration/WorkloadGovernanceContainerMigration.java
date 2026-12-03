package com.tiny.platform.migration;

import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration;
import java.util.*;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.*;
import liquibase.resource.ResourceAccessor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Splits the shared container from lazy policy content, without changing any role selection or grant. */
public final class WorkloadGovernanceContainerMigration implements CustomTaskChange {
    static final String ID="523-workload-governance-container";
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @Override public void execute(Database database)throws CustomChangeException{
        try{var c=((JdbcConnection)database.getConnection()).getUnderlyingConnection();require(!c.getAutoCommit(),"Transactional migration required");migrate(new JdbcTemplate(new SingleConnectionDataSource(c,true)));}
        catch(Exception e){throw new CustomChangeException("Reviewed governance container transition refused",e);}
    }
    static void migrate(JdbcTemplate jdbc){
        var page=jdbc.queryForMap("SELECT * FROM menu WHERE id=4411 FOR UPDATE");
        require("/platform/policies".equals(page.get("path"))&&"PLATFORM".equals(page.get("resource_level"))&&page.get("tenant_id")==null&&number(page,"type")==1&&truth(page.get("enabled")),"Reviewed platform page changed");
        var requirements=jdbc.queryForList("SELECT * FROM menu_permission_requirement WHERE menu_id=4411 ORDER BY id FOR UPDATE");
        require(requirements.size()==1&&number(requirements.getFirst(),"permission_id")==20218&&number(requirements.getFirst(),"requirement_group")==0&&!truth(requirements.getFirst().get("negated"))&&requirements.getFirst().get("fixed_grant_condition")==null,"Existing page requirements changed");
        var dependencies=jdbc.queryForList("SELECT * FROM menu_api_dependency WHERE menu_id=4411 ORDER BY api_endpoint_id FOR UPDATE");
        require(dependencies.size()==1&&number(dependencies.getFirst(),"api_endpoint_id")==20706&&"CURRENT_ACTION".equals(dependencies.getFirst().get("authorization_relation"))&&"platform:policy:read".equals(dependencies.getFirst().get("business_action")),"Page dependencies changed");
        var endpoint=jdbc.queryForMap("SELECT * FROM api_endpoint WHERE id=20706 FOR SHARE");
        require("GET".equals(endpoint.get("method"))&&"/platform/policies/proposals".equals(endpoint.get("uri"))&&number(endpoint,"required_permission_id")==20218&&endpoint.get("tenant_id")==null,"Policy list execution identity changed");
        var view=jdbc.queryForMap("SELECT * FROM ui_action WHERE id=9428 FOR UPDATE");
        require(number(view,"parent_menu_id")==4411&&"view".equals(view.get("action_key"))&&"PLATFORM".equals(view.get("resource_level"))&&view.get("tenant_id")==null&&truth(view.get("enabled")),"Existing policy view carrier changed");
        var viewRequirements=jdbc.queryForList("SELECT * FROM ui_action_permission_requirement WHERE ui_action_id=9428 ORDER BY id FOR SHARE");
        require(viewRequirements.size()==1&&number(viewRequirements.getFirst(),"permission_id")==20218&&!truth(viewRequirements.getFirst().get("negated")),"Policy view requirements changed");
        var viewDependencies=jdbc.queryForList("SELECT * FROM ui_action_api_dependency WHERE ui_action_id=9428 ORDER BY api_endpoint_id FOR UPDATE");
        require(viewDependencies.size()==1&&number(viewDependencies.getFirst(),"api_endpoint_id")==20707,"Policy view dependencies changed");
        var permission=jdbc.queryForMap("SELECT id,permission_code,enabled FROM permission WHERE tenant_id IS NULL AND permission_code='platform:workload-source:read' FOR SHARE");require(truth(permission.get("enabled")),"Workload read definition unavailable");
        long read=number(permission,"id");
        require(jdbc.queryForObject("SELECT COUNT(*) FROM ui_action a JOIN ui_action_permission_requirement r ON r.ui_action_id=a.id WHERE a.parent_menu_id=4411 AND a.action_key='workload-sources-tab' AND a.resource_level='PLATFORM' AND a.tenant_id IS NULL AND r.permission_id=? AND r.negated=FALSE",Long.class,read)==1,"Workload tab action changed");
        jdbc.update("INSERT INTO menu_permission_requirement(tenant_id,menu_id,requirement_group,sort_order,permission_id,negated) VALUES(NULL,4411,1,0,?,FALSE)",read);
        require(jdbc.update("DELETE FROM menu_api_dependency WHERE menu_id=4411 AND api_endpoint_id=20706")==1,"Page dependency changed");
        jdbc.update("INSERT INTO ui_action_api_dependency(ui_action_id,api_endpoint_id,dependency_usage,dependency_purpose,authorization_relation,business_action,execution_point) VALUES(9428,20706,'REQUIRED','AUXILIARY_READ','CURRENT_ACTION','platform:policy:read','policy-release.read')");
        require(jdbc.update("UPDATE menu SET required_permission_id=NULL,permission='',requirements_revision=requirements_revision+1,dependency_revision=dependency_revision+1 WHERE id=4411 AND requirements_revision=? AND dependency_revision=?",page.get("requirements_revision"),page.get("dependency_revision"))==1,"Page revision conflict");
        require(jdbc.update("UPDATE ui_action SET dependency_revision=dependency_revision+1 WHERE id=9428 AND dependency_revision=?",view.get("dependency_revision"))==1,"View revision conflict");
        jdbc.update("INSERT INTO runtime_version_signal(version_domain,tenant_id,scope_type,scope_id,version_value,version_seq,reason,created_at,updated_at) VALUES('MENU_CONFIG',NULL,'PLATFORM',NULL,UUID(),1,?,NOW(),NOW()) ON DUPLICATE KEY UPDATE version_value=UUID(),version_seq=version_seq+1,reason=VALUES(reason),updated_at=NOW()",ID);
        String receipt=JSON.writeValueAsString(Map.of("pageBefore",page,"requirementsBefore",requirements,"dependenciesBefore",dependencies,"viewBefore",view,"viewDependenciesBefore",viewDependencies,"workloadReadPermissionId",read,"roleSelectionsChanged",0,"businessGrantsChanged",0));
        jdbc.update("INSERT INTO operation_configuration_migration_receipt(migration_id,document,document_sha256) VALUES(?,?,?)",ID,receipt,JdbcOperationConfiguration.sha(receipt));
    }
    private static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    private static boolean truth(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()==1;}
    private static void require(boolean valid,String message){if(!valid)throw new IllegalStateException(message);}
    @Override public String getConfirmationMessage(){return "Governance container separates lazy policy content without role or business grants";}
    @Override public void setUp(){}
    @Override public void setFileOpener(ResourceAccessor accessor){}
    @Override public ValidationErrors validate(Database database){return new ValidationErrors();}
}
