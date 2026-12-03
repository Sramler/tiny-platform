package com.tiny.platform.infrastructure.auth.resource.pbac;

import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

/** Existing dev records, SELECT locks only. Every transaction rolls back; no data fixtures or DML. */
class CarrierDetailLockReadOnlyMySqlIT {
    @Test void targetIsProtectedWhileUnrelatedPrimaryRecordRemainsAvailable() throws Exception {
        if (!"tiny_web".equals(System.getenv("DB_NAME")) || System.getenv("DB_PASSWORD")==null)
            throw new IllegalStateException("Explicit tiny_web dev DB environment required");
        var ds=new DriverManagerDataSource("jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")
            +"/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000",env("DB_USER","root"),System.getenv("DB_PASSWORD"));
        var jdbc=new JdbcTemplate(ds);jdbc.setQueryTimeout(3);
        var ids=jdbc.queryForList("SELECT id FROM api_endpoint WHERE tenant_id IS NULL ORDER BY id LIMIT 2",Long.class);
        assertEquals(2,ids.size());
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(5);
        var rows=new CarrierRows(ds,new ObjectMapper());
        var context=new CarrierTransaction.Context(com.tiny.platform.testsupport.OperationConfigurationFixture.load(),1481,null,CarrierKind.API_ENDPOINT,false,"view",null,null,null,null,null,null);
        var waiting=new AtomicReference<Future<?>>();var attempting=new CountDownLatch(1);
        try(var pool=Executors.newFixedThreadPool(2)) {
            try {
                tx.executeWithoutResult(status->{
                    assertEquals(ids.getFirst().toString(),rows.readRow(context,ids.getFirst()).get("id"));
                    try {
                        pool.submit(()->tx.executeWithoutResult(other->{
                            jdbc.queryForList("SELECT id FROM api_endpoint FORCE INDEX(PRIMARY) WHERE id=? FOR UPDATE",ids.getLast());other.setRollbackOnly();
                        })).get(2,TimeUnit.SECONDS);
                        waiting.set(pool.submit(()->tx.executeWithoutResult(other->{
                            attempting.countDown();
                            jdbc.queryForList("SELECT id FROM api_endpoint FORCE INDEX(PRIMARY) WHERE id=? FOR UPDATE",ids.getFirst());other.setRollbackOnly();
                        })));
                        assertTrue(attempting.await(1,TimeUnit.SECONDS));
                        assertThrows(TimeoutException.class,()->waiting.get().get(300,TimeUnit.MILLISECONDS));
                    } catch(Exception e){throw new IllegalStateException(e);}
                    status.setRollbackOnly();
                });
            } finally {if(waiting.get()!=null)waiting.get().get(5,TimeUnit.SECONDS);}
        }
    }
    private static String env(String key,String fallback){return System.getenv().getOrDefault(key,fallback);}
}
