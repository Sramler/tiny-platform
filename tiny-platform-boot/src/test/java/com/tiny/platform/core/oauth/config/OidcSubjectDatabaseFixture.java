package com.tiny.platform.core.oauth.config;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** An empty, isolated pre-614 catalogue. Closing the keeper releases the H2 database. */
final class OidcSubjectDatabaseFixture implements AutoCloseable {
    final DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
            + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE", "sa", "");
    final JdbcTemplate jdbc = new JdbcTemplate(source);
    private final Connection keeper;

    OidcSubjectDatabaseFixture() throws SQLException {
        keeper = source.getConnection();
        jdbc.execute("CREATE TABLE `user` (id BIGINT PRIMARY KEY, username VARCHAR(128) UNIQUE)");
        jdbc.execute("CREATE TABLE oauth2_registered_client (id VARCHAR(100) PRIMARY KEY, client_id VARCHAR(100))");
        jdbc.execute("""
                CREATE TABLE oauth2_authorization (id VARCHAR(100) PRIMARY KEY, registered_client_id VARCHAR(100),
                  attributes BLOB, oidc_id_token_value BLOB, oidc_id_token_metadata BLOB,
                  access_token_value BLOB, access_token_metadata BLOB, authorization_grant_type VARCHAR(100) DEFAULT 'authorization_code')
                """);
    }

    void migrate() throws Exception {
        var upgrade = new SpringLiquibase();
        upgrade.setDataSource(source);
        upgrade.setChangeLog("classpath:db/changelog/614-oidc-public-subject-binding.yaml");
        upgrade.afterPropertiesSet();
    }

    @Override public void close() throws SQLException { keeper.close(); }
}
