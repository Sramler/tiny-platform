package com.tiny.platform.infrastructure.scheduling.service;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Opt-in SELECT-only acceptance: JSON lease CAS semantics and the already-disposed 916/920 boundary. */
class HandlerReconciliationReadOnlyMySqlIT {
    @Test void completeLeaseComparisonRejectsEveryReplacementAndDisposedRowsRemainExcluded()throws Exception{
        assertEquals("1",required("RUN_SCHEDULING_RECONCILIATION_READONLY_MYSQL_IT"));
        assertEquals("tiny_web",required("DB_NAME"));
        String url="jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")+"/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000";
        var mapper=new ObjectMapper();
        try(var connection=DriverManager.getConnection(url,required("DB_USER"),required("DB_PASSWORD"))){
            connection.setReadOnly(true);connection.setAutoCommit(false);
            var jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));jdbc.setQueryTimeout(3);
            try{
                assertEquals("tiny_web",jdbc.queryForObject("SELECT DATABASE()",String.class));
                assertEquals(required("DB_SERVER_UUID"),jdbc.queryForObject("SELECT @@server_uuid",String.class));
                for(long id:List.of(916L,920L)){
                    var rows=jdbc.queryForList("SELECT authorization_lease,reconcile_state,reconcile_reason,consumed,execution_epoch,attempt_no FROM scheduling_handler_execution WHERE instance_id=? AND attempt_no=1 AND tenant_id IS NULL",id);
                    assertEquals(1,rows.size());var row=rows.getFirst();
                    assertEquals("BLOCKED",row.get("reconcile_state"));assertEquals("RESULT_DISCARDED_OCCUPANCY_RETAINED",row.get("reconcile_reason"));assertFalse(Boolean.TRUE.equals(row.get("consumed")));
                    String document=Objects.toString(row.get("authorization_lease"));
                    assertEquals(1,jdbc.queryForObject("SELECT CAST(? AS JSON)=CAST(? AS JSON)",Integer.class,document,document));
                    @SuppressWarnings("unchecked") var original=(Map<String,Object>)mapper.readValue(document,Map.class);
                    for(String field:List.of("instanceId","delegationId","worker","epoch","until","inputHash")){
                        var changed=new LinkedHashMap<>(original);assertNotNull(changed.get(field));
                        Object value=switch(field){
                            case "instanceId","epoch"->{long next=Long.parseLong(original.get(field).toString())+1;yield original.get(field) instanceof String?Long.toString(next):next;}
                            case "delegationId"->"d1388ffd-22b2-4c51-adc6-8b89c5096b1c";
                            case "until"->Instant.parse(original.get(field).toString()).plusSeconds(1).toString();
                            default->original.get(field)+"-changed";
                        };
                        assertNotEquals(original.get(field),value);changed.put(field,value);
                        assertEquals(0,jdbc.queryForObject("SELECT CAST(? AS JSON)=CAST(? AS JSON)",Integer.class,document,mapper.writeValueAsString(changed)),field);
                    }
                    assertEquals(0L,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_handler_execution h WHERE h.instance_id=? AND h.attempt_no=1 AND h.tenant_id IS NULL AND h.consumed=FALSE AND h.local_exited=TRUE AND h.reconcile_state<>'BLOCKED' AND NOT EXISTS(SELECT 1 FROM scheduling_handler_result_disposition d WHERE d.scope_id=0 AND d.instance_id=h.instance_id AND d.tenant_id IS NULL AND d.attempt_no=h.attempt_no AND d.execution_epoch=h.execution_epoch)",Long.class,id));
                    assertEquals(1L,jdbc.queryForObject("SELECT COUNT(*) FROM scheduling_task_instance WHERE id=? AND tenant_id IS NULL AND execution_active=TRUE",Long.class,id));
                }
            }finally{connection.rollback();}
        }
    }
    private static String required(String key){String value=System.getenv(key);if(value==null||value.isBlank())throw new IllegalStateException("Explicit "+key+" required");return value;}
    private static String env(String key,String fallback){return System.getenv().getOrDefault(key,fallback);}
}
