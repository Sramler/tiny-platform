package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.time.*;
import java.util.concurrent.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Existing dev rows only: two SELECT-lock transactions, no DDL/DML, no injected database failure. */
class RoleGraphLockReadOnlyMySqlIT {
    @ParameterizedTest @ValueSource(booleans={true,false})
    void roleGraphLocksPrimaryBeforeSourcesAndLaterRoleProjection(boolean platform) throws Exception {
        if (!"tiny_web".equals(System.getenv("DB_NAME")) || System.getenv("DB_PASSWORD") == null)
            throw new IllegalStateException("Explicit tiny_web dev DB environment required");
        var data = new DriverManagerDataSource("jdbc:mysql://"+env("DB_HOST","127.0.0.1")+":"+env("DB_PORT","3306")
            +"/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000",env("DB_USER","root"),System.getenv("DB_PASSWORD"));
        var jdbc = new JdbcTemplate(data); jdbc.setQueryTimeout(3);
        long role = platform ? 1040 : 25, owner = platform ? 0 : 1;
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM role WHERE id=? AND tenant_id <=> ?",Integer.class,role,platform?null:owner));
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Long.class);
        var manager = new DataSourceTransactionManager(data);
        var reader = new TransactionTemplate(manager); reader.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); reader.setTimeout(5);
        var writer = new TransactionTemplate(manager); writer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ); writer.setTimeout(5);
        var attempting = new CountDownLatch(1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var waiting = new java.util.concurrent.atomic.AtomicReference<Future<?>>();
            try {
                reader.executeWithoutResult(status -> {
                    java.util.Set<Long> closure;
                    if (platform) closure=new JdbcPlatformRoleGrantFence(data,ZoneId.of("Asia/Shanghai"),Clock.systemUTC()).lockSources(1481);
                    else {
                        long actor=jdbc.queryForObject("SELECT principal_id FROM role_assignment WHERE tenant_id=? AND role_id=? AND principal_type='USER' AND scope_type='TENANT' AND scope_id=? ORDER BY id LIMIT 1",Long.class,owner,role,owner);
                        closure=new JdbcTenantRoleGrantFence(data,ZoneId.of("Asia/Shanghai"),Clock.systemUTC()).lockSources(actor,owner);
                    }
                    assertTrue(closure.contains(role));
                    long unrelated=jdbc.queryForList("SELECT id FROM role WHERE tenant_id <=> ? ORDER BY id",Long.class,platform?null:owner).stream().filter(value->!closure.contains(value)).findFirst().orElseThrow();
                    try {pool.submit(()->writer.executeWithoutResult(write->{jdbc.queryForList("SELECT id FROM role FORCE INDEX(PRIMARY) WHERE id=? FOR UPDATE",unrelated);write.setRollbackOnly();})).get(2,TimeUnit.SECONDS);}
                    catch(Exception failure){throw new IllegalStateException("Unrelated role must not be fenced",failure);}
                    waiting.set(pool.submit(() -> writer.executeWithoutResult(write -> {
                        attempting.countDown();
                        jdbc.queryForList("SELECT id FROM role FORCE INDEX (PRIMARY) WHERE id=? FOR UPDATE",role);
                        write.setRollbackOnly();
                    })));
                    try {
                        assertTrue(attempting.await(2,TimeUnit.SECONDS));
                        assertThrows(TimeoutException.class, () -> waiting.get().get(300,TimeUnit.MILLISECONDS),
                            "Writer must wait at the primary role anchor, before reader locks binding ranges");
                    } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException(e); }
                    jdbc.queryForList("SELECT role_id FROM role_permission WHERE role_id=? AND normalized_tenant_id=? ORDER BY permission_id FOR SHARE",role,owner);
                    jdbc.queryForList("SELECT id FROM role FORCE INDEX (PRIMARY) WHERE id=? FOR SHARE",role);
                    status.setRollbackOnly();
                });
            } finally {
                if (waiting.get()!=null) waiting.get().get(5,TimeUnit.SECONDS);
            }
        }
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM role_permission",Long.class));
    }
    private static String env(String key,String fallback) { var value=System.getenv(key);return value==null?fallback:value; }
}
