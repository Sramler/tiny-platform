package com.tiny.platform.boot;

import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuthorizationRolloutCheckpointMySqlIT {
    @Test
    void appliesHistoricalChangesThroughTheRolloutCheckpoint() throws Exception {
        String port = System.getenv("ROLLOUT_MYSQL_PORT");
        String password = System.getenv("ROLLOUT_MYSQL_PASSWORD");
        if (port == null || !port.matches("[0-9]{1,5}") || password == null) {
            throw new IllegalStateException("A disposable loopback MySQL service is required");
        }
        var source = new DriverManagerDataSource(
            "jdbc:mysql://127.0.0.1:" + port + "/tiny_rollout_ci?sslMode=DISABLED&allowPublicKeyRetrieval=true",
            "root", password);
        var jdbc = new JdbcTemplate(source);
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE()
            """, Integer.class), "The rollout test requires an empty dedicated schema");

        var liquibase = new SpringLiquibase();
        liquibase.setDataSource(source);
        liquibase.setChangeLog("classpath:db/changelog/db.changelog-master.yaml");
        liquibase.setContexts("authorization-rollout-ci");
        liquibase.setTag("authorization-rollout-before-lineage");
        liquibase.afterPropertiesSet();

        assertEquals(1, jdbc.queryForObject("""
            SELECT COUNT(*) FROM DATABASECHANGELOG
            WHERE ID = 'authorization-rollout-verification-checkpoint'
              AND TAG = 'authorization-rollout-before-lineage' AND EXECTYPE = 'EXECUTED'
            """, Integer.class));
        assertEquals(0, jdbc.queryForObject("""
            SELECT COUNT(*) FROM DATABASECHANGELOG WHERE ID = '462-resource-presentation-lineage-repair'
            """, Integer.class));
    }
}
