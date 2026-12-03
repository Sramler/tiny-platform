package com.tiny.platform.infrastructure.auth.role.pbac;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcCurrentPlatformRoleGrantReader;
import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real independent authority read while the owner's inventory is locked; no DML or fixtures. */
class RolePermissionInventoryLockReadOnlyMySqlIT {
    @Test void selfRoleInventoryDoesNotBlockIndependentDelegationProof() {
        if (!"tiny_web".equals(System.getenv("DB_NAME")) || System.getenv("DB_PASSWORD") == null)
            throw new IllegalStateException("Explicit tiny_web dev DB environment required");
        var data = new DriverManagerDataSource("jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306")
            + "/tiny_web?allowPublicKeyRetrieval=true&useSSL=false&connectTimeout=5000&socketTimeout=10000", env("DB_USER", "root"), System.getenv("DB_PASSWORD"));
        var manager = new DataSourceTransactionManager(data);
        var jdbc = new JdbcTemplate(data);
        var commands = new JdbcRolePermissionChanges(data, manager, mock(JdbcPolicyReleaseStore.class), mock(OperationRegistry.class),
            Clock.systemUTC(), ZoneId.of("Asia/Shanghai"), Duration.ofMinutes(5), ignored -> {}, ignored -> {});
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM role_permission", Long.class);
        new TransactionTemplate(manager).executeWithoutResult(status -> {
            jdbc.queryForList("SELECT id FROM role WHERE id=1040 FOR UPDATE");
            assertFalse(commands.bindings(1040, null).isEmpty());
            var grants = new JdbcCurrentPlatformRoleGrantReader(data, ZoneId.of("Asia/Shanghai"))
                .read(1481, "access:permission:grant", Instant.now());
            assertFalse(grants.isEmpty(), "Independent committed grant authority remains readable");
            status.setRollbackOnly();
        });
        assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM role_permission", Long.class));
    }
    private static String env(String key, String fallback) { var value = System.getenv(key); return value == null ? fallback : value; }
}
