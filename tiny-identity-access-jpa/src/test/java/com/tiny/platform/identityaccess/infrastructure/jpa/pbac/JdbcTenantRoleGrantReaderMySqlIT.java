package com.tiny.platform.identityaccess.infrastructure.jpa.pbac;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Explicit real-MySQL SQL contract test with a minimal owned schema, not a migration test. */
class JdbcTenantRoleGrantReaderMySqlIT {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final String ACTION = "system:user:read";
    private String database;
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private JdbcTenantRoleGrantReader reader;
    private javax.sql.DataSource dataSource;

    private com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Scope originalCredential;

    @BeforeEach
    void prepareOwnedDatabase() {
        String password = env("DB_PASSWORD", System.getenv("E2E_DB_PASSWORD"));
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        String prefix = env("PBAC_TEST_DATABASE_PREFIX", "tp_pbac_");
        if (!prefix.matches("tp_pbac_(?:[a-f0-9]{16}_)?")) { throw new IllegalArgumentException("Invalid owned test database prefix"); }
        String owned = prefix + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + owned + "`");
        database = owned;
        dataSource = new DriverManagerDataSource(base + owned + options, user, password);
        jdbc = new JdbcTemplate(dataSource);
        reader = new JdbcTenantRoleGrantReader(dataSource, ZoneOffset.UTC);
        VerifiedCredentialFixture.createActual183(jdbc);
        originalCredential=VerifiedCredentialFixture.originalRequest(jdbc,7,1L);
        jdbc.execute("CREATE TABLE tenant (id BIGINT PRIMARY KEY, enabled BOOLEAN, lifecycle_status VARCHAR(16), expires_at DATETIME)");
        jdbc.execute("CREATE TABLE `user` (id BIGINT PRIMARY KEY, enabled BOOLEAN, account_non_expired BOOLEAN, account_non_locked BOOLEAN, credentials_non_expired BOOLEAN)");
        jdbc.execute("CREATE TABLE tenant_user (id BIGINT PRIMARY KEY, user_id BIGINT, tenant_id BIGINT, status VARCHAR(16), joined_at DATETIME, left_at DATETIME)");
        jdbc.update("INSERT INTO tenant VALUES (1, TRUE, 'ACTIVE', NULL), (2, TRUE, 'ACTIVE', NULL)");
        jdbc.update("INSERT INTO `user` VALUES (7, TRUE, TRUE, TRUE, TRUE)");
        jdbc.update("INSERT INTO tenant_user VALUES (71, 7, 1, 'ACTIVE', '2026-09-19 12:00:00', NULL)");
        jdbc.execute("CREATE TABLE role (id BIGINT PRIMARY KEY, tenant_id BIGINT, role_level VARCHAR(16), enabled BOOLEAN)");
        jdbc.execute("CREATE TABLE role_assignment (id BIGINT PRIMARY KEY, principal_type VARCHAR(16), principal_id BIGINT, "
            + "role_id BIGINT, scope_type VARCHAR(16), scope_id BIGINT, tenant_id BIGINT, status VARCHAR(16), "
            + "start_time DATETIME, end_time DATETIME)");
        jdbc.execute("CREATE TABLE role_hierarchy (child_role_id BIGINT, parent_role_id BIGINT, tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE role_permission (id BIGINT AUTO_INCREMENT PRIMARY KEY,role_id BIGINT, permission_id BIGINT, normalized_tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE permission (id BIGINT PRIMARY KEY, permission_code VARCHAR(128), enabled BOOLEAN, normalized_tenant_id BIGINT)");
        jdbc.update("INSERT INTO permission VALUES (1, ?, TRUE, 1)", ACTION);
        role(1);
        role(2);
        jdbc.update("INSERT INTO role_hierarchy VALUES (1, 2, 1)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (2, 1, 1)");
        jdbc.execute("CREATE TABLE pbac_grant_condition(role_permission_id BIGINT PRIMARY KEY,condition_document TEXT)");
        jdbc.update("INSERT INTO pbac_grant_condition VALUES(1,'{\"kind\":\"constant\",\"value\":true}')");
        assignment(10, "2026-09-21 00:00:00");
        assignment(11, null);
    }

    @AfterEach
    void cleanupOwnedDatabase() {
        if(originalCredential!=null)originalCredential.close();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        if (database != null && database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + database + "`");
        }
    }

    private void role(long id) { jdbc.update("INSERT INTO role VALUES (?, 1, 'TENANT', TRUE)", id); }
    private void assignment(long id, String end) {
        jdbc.update("INSERT INTO role_assignment VALUES (?, 'USER', 7, 1, 'TENANT', 1, 1, 'ACTIVE', '2026-09-19 00:00:00', ?)", id, end);
    }

    @Test
    void retainsEachAssignmentAndValidityThroughRoleInheritance() {
        var grants = reader.read(7, 1, ACTION, NOW);
        assertEquals(List.of(10L, 11L), grants.stream().map(g -> g.assignmentId()).toList());
        assertEquals(2L, grants.getFirst().effectiveRoleId());
        assertEquals(Instant.parse("2026-09-21T00:00:00Z"), grants.getFirst().endsAt());
        assertEquals(Instant.parse("9999-12-31T23:59:59Z"), grants.getLast().endsAt());
        assertEquals(Instant.parse("2026-09-19T12:00:00Z"), grants.getFirst().startsAt());
        assertEquals(71, grants.getFirst().membershipId());
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=11");
        assertEquals(List.of(), reader.read(7, 1, ACTION, Instant.parse("2026-09-21T00:00:00Z")));
        assertEquals(List.of(), reader.read(8, 1, ACTION, NOW));
    }

    @Test
    void cannotUseDisabledOrCrossScopeRolesPermissionsAndAssignments() {
        jdbc.update("UPDATE role SET enabled=FALSE WHERE id=2");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE role SET enabled=TRUE, tenant_id=2 WHERE id=2");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE role SET tenant_id=1 WHERE id=2");
        jdbc.update("UPDATE permission SET normalized_tenant_id=2");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE permission SET normalized_tenant_id=1, enabled=FALSE");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE permission SET enabled=TRUE");
        jdbc.update("UPDATE role_assignment SET scope_type='TENANT', tenant_id=2, scope_id=2");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
    }

    @Test
    void rejectsCyclesRatherThanReturningPartiallyExpandedGrants() {
        jdbc.update("INSERT INTO role_hierarchy VALUES (2, 1, 1)");
        assertThrows(IllegalStateException.class, () -> reader.read(7, 1, ACTION, NOW));
    }

    @Test
    void rejectsUnboundedHierarchyRatherThanSilentlyTruncating() {
        for (long id = 3; id <= 34; id++) {
            role(id);
            jdbc.update("INSERT INTO role_hierarchy VALUES (?, ?, 1)", id - 1, id);
        }
        assertThrows(IllegalStateException.class, () -> reader.read(7, 1, ACTION, NOW));
    }

    @Test
    void actionMatchingIsExactEvenOnCaseInsensitiveDatabase() {
        jdbc.update("UPDATE permission SET permission_code=?", ACTION.toUpperCase(java.util.Locale.ROOT));
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        assertThrows(IllegalArgumentException.class, () -> reader.read(7, 1, "platform:*", NOW));
    }

    @Test
    void membershipAccountAndTenantLifecycleAreCurrentMandatoryFacts() {
        assertEquals(2, reader.read(7, 1, ACTION, NOW).size());
        assertEquals(List.of(), reader.read(7, 2, ACTION, NOW));
        jdbc.update("UPDATE tenant_user SET status='LEFT'");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE tenant_user SET status='ACTIVE', left_at='2026-09-20 00:00:00'");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE tenant_user SET left_at=NULL");
        for (String flag : List.of("enabled", "account_non_expired", "account_non_locked", "credentials_non_expired")) {
            jdbc.update("UPDATE `user` SET " + flag + "=FALSE");
            assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
            jdbc.update("UPDATE `user` SET " + flag + "=TRUE");
        }
        jdbc.update("UPDATE tenant SET lifecycle_status='SUSPENDED' WHERE id=1");
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
        jdbc.update("UPDATE tenant SET lifecycle_status='ACTIVE', expires_at='2026-09-20 01:00:00' WHERE id=1");
        assertEquals(Instant.parse("2026-09-20T01:00:00Z"), reader.read(7, 1, ACTION, NOW).getFirst().endsAt());
        jdbc.update("UPDATE tenant_user SET left_at='2026-09-20 00:30:00'");
        assertEquals(Instant.parse("2026-09-20T00:30:00Z"), reader.read(7, 1, ACTION, NOW).getFirst().endsAt());
    }

    @Test
    void currentReaderDoesNotReuseCallerRepeatableReadSnapshot() {
        var manager = new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(manager);
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.executeWithoutResult(status -> {
            assertEquals(2, reader.read(7, 1, ACTION, NOW).size());
            // A separate committed connection revokes membership after the caller's snapshot exists.
            try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE tenant_user SET status='LEFT'");
            } catch (java.sql.SQLException error) { throw new IllegalStateException(error); }
            assertEquals(2, reader.read(7, 1, ACTION, NOW).size());
            assertEquals(List.of(), new JdbcCurrentTenantRoleGrantReader(dataSource, ZoneOffset.UTC)
                .read(7, 1, ACTION, NOW));
        });
    }

    @Test
    void fenceRejectsMissingTransactionAndExpiredCommitRollsBackBusinessWrite() {
        var time = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        var clock = new java.time.Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var fence = new JdbcTenantRoleGrantFence(dataSource, ZoneOffset.UTC, clock);
        assertThrows(IllegalStateException.class, () -> fence.execute(7, 1, ACTION, sources -> null));
        jdbc.execute("CREATE TABLE business_result (id BIGINT PRIMARY KEY)");
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            fence.execute(7, 1, ACTION, sources -> {
                assertEquals(2, sources.grants().size());
                jdbc.update("INSERT INTO business_result VALUES (1)");
                return null;
            });
            time.set(NOW.plusSeconds(1));
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM business_result", Integer.class));
    }

    @Test
    void fenceProtectsMembershipUntilBusinessCommit() throws Exception {
        var fence = new JdbcTenantRoleGrantFence(dataSource, ZoneOffset.UTC, java.time.Clock.fixed(NOW, ZoneOffset.UTC));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        try (var pool = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var started = new java.util.concurrent.CountDownLatch(1);
            var future = new java.util.concurrent.atomic.AtomicReference<java.util.concurrent.Future<?>>();
            transaction.executeWithoutResult(status -> fence.execute(7, 1, ACTION, sources -> {
                future.set(pool.submit(() -> {
                    try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
                        started.countDown();
                        statement.executeUpdate("UPDATE tenant_user SET status='LEFT'");
                    } catch (java.sql.SQLException error) { throw new IllegalStateException(error); }
                }));
                try {
                    org.junit.jupiter.api.Assertions.assertTrue(started.await(2, java.util.concurrent.TimeUnit.SECONDS));
                    assertThrows(java.util.concurrent.TimeoutException.class,
                        () -> future.get().get(150, java.util.concurrent.TimeUnit.MILLISECONDS));
                } catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IllegalStateException(error); }
                return null;
            }));
            future.get().get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals(List.of(), reader.read(7, 1, ACTION, NOW));
    }

    @Test
    void fenceRejectsClockRegressionBeforeCommit() {
        var time = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        var clock = new java.time.Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var fence = new JdbcTenantRoleGrantFence(dataSource, ZoneOffset.UTC, clock);
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class, () -> transaction.executeWithoutResult(status -> {
            fence.execute(7, 1, ACTION, sources -> null);
            time.set(NOW.minusSeconds(1));
        }));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
