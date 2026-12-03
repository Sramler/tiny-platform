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
class JdbcPlatformRoleGrantReaderMySqlIT {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final String ACTION = "platform:role:approval:approve";
    private String database;
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private JdbcPlatformRoleGrantReader reader;
    private DriverManagerDataSource source;

    private com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Scope originalCredential;

    @BeforeEach
    void prepareOwnedDatabase() {
        String password = env("DB_PASSWORD", System.getenv("E2E_DB_PASSWORD"));
        if (password == null || password.isBlank()) { throw new IllegalStateException("DB_PASSWORD required"); }
        String base = "jdbc:mysql://" + env("DB_HOST", "127.0.0.1") + ":" + env("DB_PORT", "3306") + "/";
        String options = "?allowPublicKeyRetrieval=true&useSSL=false&serverTimezone=UTC";
        String user = env("DB_USER", "root");
        admin = new JdbcTemplate(new DriverManagerDataSource(base + options, user, password));
        String owned = "tp_pbac_" + UUID.randomUUID().toString().replace("-", "");
        admin.execute("CREATE DATABASE `" + owned + "`");
        database = owned;
        source = new DriverManagerDataSource(base + owned + options, user, password);
        var dataSource = source;
        jdbc = new JdbcTemplate(dataSource);
        reader = new JdbcPlatformRoleGrantReader(dataSource, ZoneOffset.UTC);
        VerifiedCredentialFixture.createActual183(jdbc);
        originalCredential=VerifiedCredentialFixture.originalRequest(jdbc,7,null);
        jdbc.execute("CREATE TABLE role (id BIGINT PRIMARY KEY, tenant_id BIGINT, role_level VARCHAR(16), enabled BOOLEAN)");
        jdbc.execute("CREATE TABLE role_assignment (id BIGINT PRIMARY KEY, principal_type VARCHAR(16), principal_id BIGINT, "
            + "role_id BIGINT, scope_type VARCHAR(16), scope_id BIGINT, tenant_id BIGINT, status VARCHAR(16), "
            + "start_time DATETIME, end_time DATETIME)");
        jdbc.execute("CREATE TABLE role_hierarchy (child_role_id BIGINT, parent_role_id BIGINT, tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE role_permission (id BIGINT AUTO_INCREMENT PRIMARY KEY,role_id BIGINT, permission_id BIGINT, normalized_tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE permission (id BIGINT PRIMARY KEY, permission_code VARCHAR(128), enabled BOOLEAN, normalized_tenant_id BIGINT)");
        jdbc.update("INSERT INTO permission VALUES (1, ?, TRUE, 0)", ACTION);
        role(1);
        role(2);
        jdbc.update("INSERT INTO role_hierarchy VALUES (1, 2, NULL)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (2, 1, 0)");
        jdbc.execute("CREATE TABLE pbac_grant_condition(role_permission_id BIGINT PRIMARY KEY,condition_document TEXT)");
        jdbc.update("INSERT INTO pbac_grant_condition VALUES(1,'{\"kind\":\"constant\",\"value\":true}')");
        assignment(10, "2026-09-21 00:00:00");
        assignment(11, null);
    }

    @AfterEach
    void cleanupOwnedDatabase() {
        if(originalCredential!=null)originalCredential.close();
        com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.clear();
        if (database != null && database.matches("tp_pbac_[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + database + "`");
        }
    }

    private void role(long id) { jdbc.update("INSERT INTO role VALUES (?, NULL, 'PLATFORM', TRUE)", id); }
    private void assignment(long id, String end) {
        jdbc.update("INSERT INTO role_assignment VALUES (?, 'USER', 7, 1, 'PLATFORM', NULL, NULL, 'ACTIVE', '2026-09-19 00:00:00', ?)", id, end);
    }

    @Test
    void retainsEachAssignmentAndValidityThroughRoleInheritance() {
        var grants = reader.read(7, ACTION, NOW);
        assertEquals(List.of(10L, 11L), grants.stream().map(g -> g.assignmentId()).toList());
        assertEquals(2L, grants.getFirst().effectiveRoleId());
        assertEquals(Instant.parse("2026-09-21T00:00:00Z"), grants.getFirst().endsAt());
        assertEquals(Instant.MAX, grants.getLast().endsAt());
        jdbc.update("UPDATE role_assignment SET status='REVOKED' WHERE id=11");
        assertEquals(List.of(), reader.read(7, ACTION, Instant.parse("2026-09-21T00:00:00Z")));
        assertEquals(List.of(), reader.read(8, ACTION, NOW));
    }

    @Test
    void cannotUseDisabledOrCrossScopeRolesPermissionsAndAssignments() {
        jdbc.update("UPDATE role SET enabled=FALSE WHERE id=2");
        assertEquals(List.of(), reader.read(7, ACTION, NOW));
        jdbc.update("UPDATE role SET enabled=TRUE, tenant_id=1 WHERE id=2");
        assertEquals(List.of(), reader.read(7, ACTION, NOW));
        jdbc.update("UPDATE role SET tenant_id=NULL WHERE id=2");
        jdbc.update("UPDATE permission SET normalized_tenant_id=1");
        assertEquals(List.of(), reader.read(7, ACTION, NOW));
        jdbc.update("UPDATE permission SET normalized_tenant_id=0, enabled=FALSE");
        assertEquals(List.of(), reader.read(7, ACTION, NOW));
        jdbc.update("UPDATE permission SET enabled=TRUE");
        jdbc.update("UPDATE role_assignment SET scope_type='TENANT', tenant_id=1, scope_id=1");
        assertEquals(List.of(), reader.read(7, ACTION, NOW));
    }

    @Test
    void rejectsCyclesRatherThanReturningPartiallyExpandedGrants() {
        jdbc.update("INSERT INTO role_hierarchy VALUES (2, 1, NULL)");
        assertThrows(IllegalStateException.class, () -> reader.read(7, ACTION, NOW));
    }

    @Test
    void rejectsUnboundedHierarchyRatherThanSilentlyTruncating() {
        for (long id = 3; id <= 34; id++) {
            role(id);
            jdbc.update("INSERT INTO role_hierarchy VALUES (?, ?, NULL)", id - 1, id);
        }
        assertThrows(IllegalStateException.class, () -> reader.read(7, ACTION, NOW));
    }

    @Test
    void actionMatchingIsExactEvenOnCaseInsensitiveDatabase() {
        jdbc.update("UPDATE permission SET permission_code=?", ACTION.toUpperCase(java.util.Locale.ROOT));
        assertEquals(List.of(), reader.read(7, ACTION, NOW));
        assertThrows(IllegalArgumentException.class, () -> reader.read(7, "platform:*", NOW));
    }

    @Test
    void noncanonicalSourceDiscriminatorsCannotBecomeGrantsThroughDatabaseCollation() {
        for (String column : List.of("principal_type", "scope_type", "status")) {
            String canonical = switch (column) {
                case "principal_type" -> "USER";
                case "scope_type" -> "PLATFORM";
                default -> "ACTIVE";
            };
            for (String invalid : List.of(canonical.toLowerCase(java.util.Locale.ROOT), canonical + " ")) {
                jdbc.update("UPDATE role_assignment SET " + column + "=?", invalid);
                assertEquals(List.of(), reader.read(7, ACTION, NOW), column + " must be canonical");
            }
            jdbc.update("UPDATE role_assignment SET " + column + "=?", canonical);
            assertEquals(2, reader.read(7, ACTION, NOW).size());
        }
        for (long roleId : List.of(1L, 2L)) {
            for (String invalid : List.of("platform", "PLATFORM ")) {
                jdbc.update("UPDATE role SET role_level=? WHERE id=?", invalid, roleId);
                assertEquals(List.of(), reader.read(7, ACTION, NOW), "Direct and inherited roles must be canonical");
            }
            jdbc.update("UPDATE role SET role_level='PLATFORM' WHERE id=?", roleId);
            assertEquals(2, reader.read(7, ACTION, NOW).size());
        }
    }

    @Test
    void nonBooleanEnabledValuesCannotAuthorize() {
        for (int invalid : List.of(-1, 2)) {
            jdbc.update("UPDATE role SET enabled=? WHERE id=2", invalid);
            assertEquals(List.of(), reader.read(7, ACTION, NOW));
            jdbc.update("UPDATE role SET enabled=1 WHERE id=2");
            jdbc.update("UPDATE permission SET enabled=?", invalid);
            assertEquals(List.of(), reader.read(7, ACTION, NOW));
            jdbc.update("UPDATE permission SET enabled=1");
        }
        assertEquals(2, reader.read(7, ACTION, NOW).size());
    }

    private void platformIdentity() {
        jdbc.execute("CREATE TABLE `user` (id BIGINT PRIMARY KEY,enabled BOOLEAN,account_non_expired BOOLEAN,account_non_locked BOOLEAN,credentials_non_expired BOOLEAN)");
        jdbc.execute("CREATE TABLE platform_user_profile (user_id BIGINT PRIMARY KEY,status VARCHAR(16))");
        jdbc.update("INSERT INTO `user` VALUES (7,1,1,1,1)");
        jdbc.update("INSERT INTO platform_user_profile VALUES (7,'ACTIVE')");
    }
    private org.springframework.transaction.support.TransactionTemplate fencedTransaction() {
        var transaction = new org.springframework.transaction.support.TransactionTemplate(
            new org.springframework.jdbc.datasource.DataSourceTransactionManager(source));
        transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return transaction;
    }
    @Test
    void platformFenceRequiresOwnedTransactionAndStrictCurrentIdentity() {
        platformIdentity();
        var fence = new JdbcPlatformRoleGrantFence(source, ZoneOffset.UTC, java.time.Clock.fixed(NOW, ZoneOffset.UTC));
        assertThrows(IllegalStateException.class, () -> fence.execute(7, ACTION, current -> current.grants().size()));
        Integer grantCount = fencedTransaction().execute(status -> fence.execute(7, ACTION, current -> current.grants().size()));
        assertEquals(2, grantCount);
        for (String column : List.of("enabled", "account_non_expired", "account_non_locked", "credentials_non_expired")) {
            for (Integer value : java.util.Arrays.asList(0, 2, -1, null)) {
                jdbc.update("UPDATE `user` SET " + column + "=? WHERE id=7", value);
                assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class,
                    () -> fencedTransaction().execute(status -> fence.execute(7, ACTION, current -> true)));
            }
            jdbc.update("UPDATE `user` SET " + column + "=1 WHERE id=7");
        }
        for (String value : List.of("active", "ACTIVE ", "DISABLED")) {
            jdbc.update("UPDATE platform_user_profile SET status=?", value);
            assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class,
                () -> fencedTransaction().execute(status -> fence.execute(7, ACTION, current -> true)));
        }
    }
    @Test
    void platformFenceSeesRevocationPastOldRepeatableReadSnapshot() {
        platformIdentity();
        var fence = new JdbcPlatformRoleGrantFence(source, ZoneOffset.UTC, java.time.Clock.fixed(NOW, ZoneOffset.UTC));
        fencedTransaction().executeWithoutResult(status -> {
            assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM role_assignment WHERE status='ACTIVE'", Integer.class));
            try (var connection = source.getConnection(); var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE role_assignment SET status='REVOKED'");
            } catch (java.sql.SQLException failure) { throw new IllegalStateException(failure); }
            assertThrows(JdbcPlatformRoleGrantFence.SourceRejected.class, () -> fence.execute(7, ACTION, current -> true));
        });
    }
    @Test
    void platformFenceExpiryRollsBackBusinessBeforeCommit() {
        platformIdentity();
        var now = new java.util.concurrent.atomic.AtomicReference<>(NOW);
        var clock = new java.time.Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return now.get(); }
        };
        var fence = new JdbcPlatformRoleGrantFence(source, ZoneOffset.UTC, clock);
        assertThrows(IllegalStateException.class, () -> fencedTransaction().execute(status -> {
            fence.execute(7, ACTION, current -> { jdbc.update("UPDATE role SET enabled=0 WHERE id=2"); return true; });
            now.set(NOW.plusSeconds(2));
            return true;
        }));
        assertEquals(1, jdbc.queryForObject("SELECT CAST(enabled AS SIGNED) FROM role WHERE id=2", Integer.class));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
