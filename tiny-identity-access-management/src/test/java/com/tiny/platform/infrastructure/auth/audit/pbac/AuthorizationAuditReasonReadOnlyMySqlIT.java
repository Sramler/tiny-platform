package com.tiny.platform.infrastructure.auth.audit.pbac;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Explicitly opted-in MySQL expression test: only SELECT over parameterized derived rows, no fixtures or DDL/DML. */
class AuthorizationAuditReasonReadOnlyMySqlIT {
    private static final String REASON="SOURCE_PRECONDITION_REJECTED";
    private static final String PERMISSION="workflow:content:validate";
    private record Row(long id,String scope,Long tenant,String module,long actor,String permission,String resultReason,String detail){}
    private static Row row(long id,String result,String detail){return new Row(id,"PLATFORM",null,"workflow-content",3289,PERMISSION,result,detail);}

    @Test void formalColumnAndHistoricalDetailAreBothSearchable() throws Exception {
        assertEquals(List.of(1L,2L,3L),matching(List.of(
            row(1,REASON,"{}"),
            row(2,null,"{\"reason\":\""+REASON+"\"}"),
            row(3,"OTHER_RESULT","{\"reason\":\""+REASON+"\"}"),
            row(4,"OTHER_RESULT","{\"reason\":\"OTHER_DETAIL\"}")),"PLATFORM",null));
    }

    @Test void malformedEmptyAndNullHistoryCannotFailTheQueryOrInventAMatch() throws Exception {
        assertEquals(List.of(1L,2L),matching(List.of(
            row(1,REASON,"not-json"),row(2,REASON,null),
            row(3,null,"{broken"),row(4,null,""),row(5,null,null),
            row(6,null,"null"),row(7,null,"{}"),row(8,null,"{\"reason\":null}"),row(9,null,"[]")),"PLATFORM",null));
    }

    @Test void reasonAlternativesCannotEscapeCombinedPlatformFilters() throws Exception {
        String legacy="{\"reason\":\""+REASON+"\"}";
        assertEquals(List.of(1L),matching(List.of(
            row(1,REASON,"{}"),
            new Row(2,"TENANT",7L,"workflow-content",3289,PERMISSION,REASON,"{}"),
            new Row(3,"PLATFORM",null,"hidden-module",3289,PERMISSION,null,legacy),
            new Row(4,"PLATFORM",null,"workflow-content",7,PERMISSION,REASON,"{}"),
            new Row(5,"PLATFORM",null,"workflow-content",3289,"workflow:content:normalize",null,legacy),
            new Row(6,"PLATFORM",7L,"workflow-content",3289,PERMISSION,null,legacy)),"PLATFORM",null));
    }

    @Test void tenantFiltersKeepExactOwnershipAndPolicyConditionsForBothReasonBranches() throws Exception {
        String legacy="{\"reason\":\""+REASON+"\"}";
        assertEquals(List.of(1L,2L),matching(List.of(
            new Row(1,"TENANT",7L,"workflow-content",3289,PERMISSION,REASON,"not-json"),
            new Row(2,"TENANT",7L,"workflow-content",3289,PERMISSION,null,legacy),
            new Row(3,"TENANT",8L,"workflow-content",3289,PERMISSION,null,legacy),
            row(4,REASON,"{}"),
            new Row(5,"TENANT",7L,"hidden-module",3289,PERMISSION,REASON,"{}")),"TENANT",7L));
    }

    private static List<Long> matching(List<Row> rows,String scope,Long tenant) throws Exception {
        if(!"1".equals(System.getenv("RUN_AUDIT_REASON_READ_ONLY_MYSQL_IT"))||!"tiny_web".equals(System.getenv("DB_NAME")))
            throw new IllegalStateException("Explicit read-only tiny_web audit reason verification opt-in required");
        String password=required("DB_PASSWORD"),expectedServer=required("DB_SERVER_UUID");
        String url="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000";
        try(var connection=DriverManager.getConnection(url,env("DB_USER","root"),password)){
            connection.setReadOnly(true);assertTrue(connection.isReadOnly());
            var jdbc=new NamedParameterJdbcTemplate(new SingleConnectionDataSource(connection,true));
            assertEquals("tiny_web",jdbc.getJdbcTemplate().queryForObject("SELECT DATABASE()",String.class));
            assertEquals(expectedServer,jdbc.getJdbcTemplate().queryForObject("SELECT @@server_uuid",String.class));
            var params=new HashMap<String,Object>();var parts=new ArrayList<String>();
            for(int i=0;i<rows.size();i++){
                Row row=rows.get(i);String suffix=Integer.toString(i);
                parts.add("SELECT :id"+suffix+" id,CAST(:scope"+suffix+" AS CHAR) scope_type,CAST(:tenant"+suffix+" AS SIGNED) tenant_id,CAST(:module"+suffix+" AS CHAR) module,:actor"+suffix+" actor_user_id,CAST(:permission"+suffix+" AS CHAR) resource_permission,CAST(:result"+suffix+" AS CHAR) result_reason,CAST(:detail"+suffix+" AS CHAR) event_detail");
                params.put("id"+suffix,row.id());params.put("scope"+suffix,row.scope());params.put("tenant"+suffix,row.tenant());params.put("module"+suffix,row.module());params.put("actor"+suffix,row.actor());params.put("permission"+suffix,row.permission());params.put("result"+suffix,row.resultReason());params.put("detail"+suffix,row.detail());
            }
            var predicate=new StringBuilder("a.scope_type=:scope AND a.tenant_id <=> :tenant AND a.module=:allowedModule AND a.actor_user_id=:actor AND a.resource_permission=:permission");
            params.put("scope",scope);params.put("tenant",tenant);params.put("allowedModule","workflow-content");params.put("actor",3289L);params.put("permission",PERMISSION);
            JdbcAuthorizationAuditQueries.addReasonFilter(predicate,params,REASON);
            return jdbc.queryForList("SELECT a.id FROM ("+String.join(" UNION ALL ",parts)+") a WHERE "+predicate+" ORDER BY a.id",params,Long.class);
        }
    }
    private static String required(String key){String value=System.getenv(key);if(value==null||value.isBlank())throw new IllegalStateException(key+" required");return value;}
    private static String env(String key,String fallback){String value=System.getenv(key);return value==null||value.isBlank()?fallback:value;}
}
