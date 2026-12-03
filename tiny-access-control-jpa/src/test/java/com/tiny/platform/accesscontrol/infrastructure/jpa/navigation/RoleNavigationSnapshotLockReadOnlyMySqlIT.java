package com.tiny.platform.accesscontrol.infrastructure.jpa.navigation;

import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

/** Existing dev rows only: no DDL, DML, fixtures or account changes. */
class RoleNavigationSnapshotLockReadOnlyMySqlIT {
    @Test void concurrentSnapshotsDoNotUpgradeSharedSourceRoleLocks() throws Exception {
        if (!"tiny_web".equals(System.getenv("DB_NAME")) || System.getenv("DB_PASSWORD") == null)
            throw new IllegalStateException("Explicit tiny_web dev database required");
        var source = new DriverManagerDataSource("jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306")
            + "/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000", env("DB_USER", "root"), System.getenv("DB_PASSWORD"));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<String> read = () -> {
                var jdbc = new JdbcTemplate(source);jdbc.setQueryTimeout(5);
                var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
                tx.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);tx.setTimeout(10);
                return tx.execute(status -> {
                    status.setRollbackOnly();
                    jdbc.queryForList("SELECT id FROM role WHERE id=1040 FOR SHARE");
                    await(barrier);
                    var snapshot = new JdbcRoleNavigationStore(jdbc).snapshot(1040,"PLATFORM",null);
                    await(barrier); // Both snapshots must complete while the other transaction still holds its locks.
                    assertFalse(snapshot.nodes().isEmpty());
                    return snapshot.revision();
                });
            };
            var first = pool.submit(read);var second = pool.submit(read);
            assertEquals(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
        }
    }
    private static void await(CyclicBarrier barrier) {
        try { barrier.await(4,TimeUnit.SECONDS); }
        catch (Exception failure) { throw new IllegalStateException("Concurrent navigation reads blocked each other",failure); }
    }
    private static String env(String key,String fallback) { var value=System.getenv(key);return value==null?fallback:value; }
}
