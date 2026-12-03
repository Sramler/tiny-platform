package com.tiny.platform.boot;

import com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Publication uses the same business-owned contracts as migrations and execution. */
@Configuration(proxyBeanMethods = false)
public class PbacCompositionConfiguration {
    @Bean
    @org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization
    public OperationRegistry pbacOperationRegistry(DataSource source, org.springframework.transaction.PlatformTransactionManager manager) {
        var store = new com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcOperationConfiguration(source, manager);
        store.get();
        return OperationRegistry.configured(store);
    }

    @Bean
    public JdbcPolicyReleaseStore pbacPolicyReleaseStore(DataSource dataSource, OperationRegistry registry,
            org.springframework.transaction.PlatformTransactionManager transactionManager) {
        return new JdbcPolicyReleaseStore(dataSource, registry, Set.of(), transactionManager);
    }
}
