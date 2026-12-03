package com.tiny.platform.boot.pbac;

import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcTenantRoleGrantReader;
import com.tiny.platform.infrastructure.auth.user.pbac.JdbcTenantUserDetailAuthorization;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.core.oauth.model.SecurityUser;
import com.tiny.platform.core.oauth.tenant.TenantContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import java.util.Set;
import java.util.ArrayList;
import java.time.Clock;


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
class TenantUserDetailPbacMySqlIT {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final String ACTION = "system:user:read";
    private String database;
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private JdbcTenantRoleGrantReader reader;
    private javax.sql.DataSource dataSource;
    private JdbcPolicyReleaseStore store;
    private JdbcTenantUserDetailAuthorization detail;
    private TransactionTemplate tx;
    private final List<PbacExecutionService.AuditRecord> audits = new ArrayList<>();

    @BeforeEach
    void prepareOwnedDatabase() throws Exception {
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
        jdbc.execute("CREATE TABLE role_permission (role_id BIGINT, permission_id BIGINT, normalized_tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE permission (id BIGINT PRIMARY KEY, permission_code VARCHAR(128), enabled BOOLEAN, normalized_tenant_id BIGINT)");
        jdbc.update("INSERT INTO permission VALUES (1, ?, TRUE, 1)", ACTION);
        role(1);
        role(2);
        jdbc.update("INSERT INTO role_hierarchy VALUES (1, 2, 1)");
        jdbc.update("INSERT INTO role_permission VALUES (2, 1, 1)");
        assignment(10, "2026-09-21 00:00:00");
        assignment(11, null);
        jdbc.execute("ALTER TABLE `user` ADD username VARCHAR(64), ADD nickname VARCHAR(64), ADD user_code VARCHAR(64), ADD last_login_at DATETIME, ADD failed_login_count INT, ADD last_failed_login_at DATETIME");
        jdbc.update("INSERT INTO `user` (id,enabled,account_non_expired,account_non_locked,credentials_non_expired,username,nickname,user_code) VALUES (8,TRUE,TRUE,TRUE,TRUE,'target','old','u8'), (9,TRUE,TRUE,TRUE,TRUE,'other','other','u9')");
        jdbc.update("INSERT INTO tenant_user VALUES (81,8,1,'ACTIVE','2026-09-19 00:00:00',NULL), (92,9,2,'ACTIVE','2026-09-19 00:00:00',NULL)");
        var liquibase = new liquibase.integration.spring.SpringLiquibase();
        liquibase.setDataSource(dataSource); liquibase.setChangeLog("classpath:db/changelog/279-pbac-policy-release.yaml"); liquibase.afterPropertiesSet();
        var registry = OperationRegistry.aggregate(List.of(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-user-detail"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        store = new JdbcPolicyReleaseStore(dataSource, registry, Set.of());
        store.bootstrapIsolatedValidation(0, release(1, new PolicyModel.Constant(true)), "fixture");
        detail = new JdbcTenantUserDetailAuthorization(dataSource, store, registry, Clock.fixed(NOW, ZoneOffset.UTC), ZoneOffset.UTC, audits::add);
        tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var principal = new SecurityUser(7L, 1L, "reader", "", List.of(), true,true,true,true);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal,null,List.of()));
        TenantContext.setActiveScopeType("TENANT"); TenantContext.setActiveScopeId(1L); TenantContext.setActiveTenantId(1L);
    }

    @AfterEach
    void cleanupOwnedDatabase() {
        SecurityContextHolder.clearContext(); TenantContext.clear();
        if (database != null && database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + database + "`");
        }
    }

    private void role(long id) { jdbc.update("INSERT INTO role VALUES (?, 1, 'TENANT', TRUE)", id); }
    private void assignment(long id, String end) {
        jdbc.update("INSERT INTO role_assignment VALUES (?, 'USER', 7, 1, 'TENANT', 1, 1, 'ACTIVE', '2026-09-19 00:00:00', ?)", id, end);
    }

    private PolicyRelease release(long epoch, PolicyModel.Condition condition) {
        return new PolicyRelease(epoch, List.of(new PolicyModel.Policy("tenant-detail", new PolicyModel.Scope(PolicyModel.ScopeKind.TENANT,"1"),
            ACTION,("tenant-user"),PolicyModel.Effect.ALLOW,condition,Set.of())), List.of());
    }

    @Test void currentTenantDetailNeedsPolicyAndRecordsCorrelatedSources() {
        assertEquals("old", tx.execute(status -> detail.read(8, user -> user.getNickname()).orElseThrow()));
        assertEquals(PolicyModel.Outcome.ALLOW, audits.getLast().decision().outcome());
        assertEquals(2, audits.getLast().decision().grantIds().size());
        store.bootstrapIsolatedValidation(1, release(2, new PolicyModel.Same((new PolicyModel.Attribute(PolicyModel.Namespace.SUBJECT,"id")),(new PolicyModel.Attribute(PolicyModel.Namespace.RESOURCE,"id")))),"fixture");
        assertThrows(PbacExecutionService.AuthorizationRejected.class, () -> tx.execute(status -> detail.read(8, user -> user.getNickname())));
    }

    @Test void crossTenantObjectAndSpoofedActiveContextAreDenied() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> tx.execute(status -> detail.read(9, user -> user.getNickname())));
        TenantContext.setActiveTenantId(2L); TenantContext.setActiveScopeId(2L);
        assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> tx.execute(status -> detail.read(8, user -> user.getNickname())));
    }

    @Test void targetProjectionIsCurrentDespiteOlderCallerRepeatableReadSnapshot() {
        tx.executeWithoutResult(status -> {
            assertEquals("old", jdbc.queryForObject("SELECT nickname FROM `user` WHERE id=8",String.class));
            try(var connection=dataSource.getConnection();var statement=connection.createStatement()) {
                statement.executeUpdate("UPDATE `user` SET nickname='current' WHERE id=8");
            } catch(java.sql.SQLException error) { throw new IllegalStateException(error); }
            assertEquals("old", jdbc.queryForObject("SELECT nickname FROM `user` WHERE id=8",String.class));
            assertEquals("current",detail.read(8,user -> user.getNickname()).orElseThrow());
        });
    }

    @Test void membershipRevocationAndAuditFailureBlockProjection() {
        jdbc.update("UPDATE tenant_user SET status='LEFT' WHERE id=71");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> tx.execute(status -> detail.read(8,user -> { throw new AssertionError("must not project"); })));
        jdbc.update("UPDATE tenant_user SET status='ACTIVE' WHERE id=71");
        var registry=OperationRegistry.aggregate(List.of(ExecutionContract.materialize(com.tiny.platform.accesscontrol.domain.pbac.OperationContracts.requireModule("tenant-user-detail"),com.tiny.platform.testsupport.OperationConfigurationFixture.load())));
        detail=new JdbcTenantUserDetailAuthorization(dataSource,store,registry,Clock.fixed(NOW,ZoneOffset.UTC),ZoneOffset.UTC,
            record -> { throw new IllegalStateException("audit unavailable"); });
        assertThrows(IllegalStateException.class, () -> tx.execute(status -> detail.read(8,user -> { throw new AssertionError("must not project"); })));
    }

    @Test void malformedTargetBooleanCannotBecomeAnAllowingFact() {
        jdbc.update("UPDATE `user` SET enabled=2 WHERE id=8");
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> tx.execute(status -> detail.read(8,user -> { throw new AssertionError("must not project"); })));
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
