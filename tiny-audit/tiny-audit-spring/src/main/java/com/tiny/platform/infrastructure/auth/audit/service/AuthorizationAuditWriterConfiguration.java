package com.tiny.platform.infrastructure.auth.audit.service;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AuthorizationAuditWriterConfiguration {
    // The private pool is deliberately not a DataSource bean: it must not replace Boot's primary datasource.
    @Bean(destroyMethod = "close")
    public JdbcDurableAuthorizationAuditWriter durableAuthorizationAuditWriter(DataSource primary,
            @Value("${tiny.audit.decision-pool.maximum-size:4}") int maximumSize) {
        if (!(primary instanceof HikariDataSource hikari) || hikari.getJdbcUrl() == null) {
            throw new IllegalStateException("Decision audit requires the configured Hikari JDBC datasource");
        }
        if (maximumSize < 1 || maximumSize > 32) throw new IllegalArgumentException("Decision audit pool size must be 1..32");
        var config = new HikariConfig();
        config.setPoolName("authorization-decision-audit");
        config.setJdbcUrl(hikari.getJdbcUrl());
        config.setUsername(hikari.getUsername());
        config.setPassword(hikari.getPassword());
        if (hikari.getDriverClassName() != null) config.setDriverClassName(hikari.getDriverClassName());
        config.setDataSourceProperties(hikari.getDataSourceProperties());
        config.addDataSourceProperty("rewriteBatchedStatements", "true");
        config.setConnectionInitSql(hikari.getConnectionInitSql());
        config.setCatalog(hikari.getCatalog());
        config.setSchema(hikari.getSchema());
        config.setMaximumPoolSize(maximumSize);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(5000);
        config.setValidationTimeout(2000);
        config.setInitializationFailTimeout(-1);
        config.setAutoCommit(true);
        var pool = new HikariDataSource(config);
        return new JdbcDurableAuthorizationAuditWriter(pool, pool);
    }
}
