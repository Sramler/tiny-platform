package com.tiny.platform.examples.mysql.infrastructure;

import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Isolated example database only; never reuse the platform datasource or run DDL with it. */
public final class ExampleDatabase {
    private ExampleDatabase() { }

    public static DataSource connect(String url, String user, String password) {
        if (url == null || !url.matches("jdbc:mysql://[^/?]+/(tiny_scheduling_example|tp_example_[a-z0-9]{8,32})(\\?.*)?")) {
            throw new IllegalArgumentException("Dedicated example database required");
        }
        if (user == null || user.isBlank() || "root".equalsIgnoreCase(user) || password == null || password.isBlank()) {
            throw new IllegalArgumentException("Dedicated database credentials required");
        }
        return new DriverManagerDataSource(url, user, password);
    }

    /** Migration entry point; runtime wiring must use a separate DML-only account. */
    public static void migrate(DataSource source) throws Exception {
        SpringLiquibase migration = new SpringLiquibase();
        migration.setDataSource(source);
        migration.setChangeLog("classpath:mysql-example/changelog.yaml");
        migration.afterPropertiesSet();
    }
}
