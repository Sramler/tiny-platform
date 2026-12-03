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
class JdbcAuthorizationSourceProofReaderMySqlIT {
    private static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    private static final String ACTION = "system:user:read";
    private String database;
    private JdbcTemplate admin;
    private JdbcTemplate jdbc;
    private JdbcAuthorizationSourceProofReader reader;
    private org.springframework.transaction.support.TransactionTemplate transaction;
    private javax.sql.DataSource dataSource;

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
        reader = new JdbcAuthorizationSourceProofReader(dataSource, ZoneOffset.UTC);
        transaction = new org.springframework.transaction.support.TransactionTemplate(new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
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
        jdbc.execute("CREATE TABLE role_hierarchy (id BIGINT AUTO_INCREMENT PRIMARY KEY, child_role_id BIGINT, parent_role_id BIGINT, tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE role_permission (id BIGINT AUTO_INCREMENT PRIMARY KEY, role_id BIGINT, permission_id BIGINT, normalized_tenant_id BIGINT)");
        jdbc.execute("CREATE TABLE permission (id BIGINT PRIMARY KEY, permission_code VARCHAR(128), enabled BOOLEAN, normalized_tenant_id BIGINT)");
        jdbc.update("INSERT INTO permission VALUES (1, ?, TRUE, 1)", ACTION);
        role(1);
        role(2);
        jdbc.update("INSERT INTO role_hierarchy(child_role_id,parent_role_id,tenant_id) VALUES (1, 2, 1)");
        jdbc.update("INSERT INTO role_permission(role_id,permission_id,normalized_tenant_id) VALUES (2, 1, 1)");
        assignment(10, "2026-09-21 00:00:00");
        assignment(11, null);
        jdbc.execute("CREATE TABLE pbac_grant_condition(role_permission_id BIGINT PRIMARY KEY,condition_document TEXT,revision BIGINT)");
        jdbc.execute("CREATE TABLE pbac_authorization_source_revision(source_kind VARCHAR(32),source_id BIGINT,generation BIGINT,PRIMARY KEY(source_kind,source_id))");
        for(var table: java.util.Map.of("USER","user","TENANT","tenant","MEMBERSHIP","tenant_user","ROLE","role","ASSIGNMENT","role_assignment","HIERARCHY","role_hierarchy","ROLE_PERMISSION","role_permission","PERMISSION","permission").entrySet())
            jdbc.execute("INSERT INTO pbac_authorization_source_revision SELECT '"+table.getKey()+"',id,1 FROM `"+table.getValue()+"`");
    }

    @AfterEach
    void cleanupOwnedDatabase() {
        if (database != null && database.matches("tp_pbac_(?:[a-f0-9]{16}_)?[a-f0-9]{32}")) {
            admin.execute("DROP DATABASE `" + database + "`");
        }
    }

    private void role(long id) { jdbc.update("INSERT INTO role VALUES (?, 1, 'TENANT', TRUE)", id); }
    private void assignment(long id, String end) {
        jdbc.update("INSERT INTO role_assignment VALUES (?, 'USER', 7, 1, 'TENANT', 1, 1, 'ACTIVE', '2026-09-19 00:00:00', ?)", id, end);
    }

    @Test void missingNativeConditionNeverBecomesUnconditional() {
        assertEquals(List.of(),transaction.execute(status->reader.read(7,"TENANT",1L,ACTION,NOW)));
        nativeCondition();
        var sources=transaction.execute(status->reader.read(7,"TENANT",1L,ACTION,NOW));
        assertEquals(2,sources.size());
        assertEquals("{\"kind\":\"constant\",\"value\":false}",sources.getFirst().conditionDocument());
        assertEquals(List.of(10L,11L),sources.stream().map(g->g.assignmentId()).toList());
    }
    @Test void originalGenerationCannotMatchRecreatedAssignment() {
        nativeCondition();
        var original=transaction.execute(status->reader.read(7,"TENANT",1L,ACTION,NOW));
        jdbc.update("DELETE FROM role_assignment WHERE id=10");
        jdbc.update("UPDATE pbac_authorization_source_revision SET generation=generation+1 WHERE source_kind='ASSIGNMENT' AND source_id=10");
        assignment(10,"2026-09-21 00:00:00");
        jdbc.update("UPDATE pbac_authorization_source_revision SET generation=generation+1 WHERE source_kind='ASSIGNMENT' AND source_id=10");
        var changed=transaction.execute(status->reader.read(7,"TENANT",1L,ACTION,NOW));
        org.junit.jupiter.api.Assertions.assertNotEquals(original.getFirst().lineage(),changed.getFirst().lineage());
        assertEquals(original.getLast(),changed.getLast());
    }
    @Test void sourceConditionRevisionChangesOriginalProof() {
        nativeCondition(); var original=transaction.execute(status->reader.read(7,"TENANT",1L,ACTION,NOW));
        jdbc.update("UPDATE pbac_grant_condition SET revision=revision+1,condition_document='{\"kind\":\"constant\",\"value\":true}'");
        jdbc.update("UPDATE pbac_authorization_source_revision SET generation=generation+1 WHERE source_kind='CONDITION'");
        var changed=transaction.execute(status->reader.read(7,"TENANT",1L,ACTION,NOW));
        org.junit.jupiter.api.Assertions.assertNotEquals(original.getFirst(),changed.getFirst());
        assertThrows(IllegalStateException.class,()->reader.read(7,"TENANT",1L,ACTION,NOW));
    }
    private void nativeCondition() {
        jdbc.update("INSERT INTO pbac_grant_condition VALUES(1,'{\"kind\":\"constant\",\"value\":false}',0)");
        jdbc.update("INSERT INTO pbac_authorization_source_revision VALUES('CONDITION',1,1)");
    }
    private static String env(String key,String fallback) { var value=System.getenv(key);return value==null||value.isBlank()?fallback:value; }
}
