package com.tiny.platform.workflow.camunda7.pbac;

import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.camunda.bpm.engine.impl.cfg.AbstractProcessEnginePlugin;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.spring.SpringTransactionsProcessEngineConfiguration;
import org.springframework.transaction.*;
import org.springframework.transaction.support.DefaultTransactionDefinition;

/** Engine jobs and domain final writes share the same explicitly declared RR transaction. */
public final class WorkflowRepeatableReadTransactionPlugin extends AbstractProcessEnginePlugin {
    private final DataSource ownerSource;
    private final PlatformTransactionManager ownerManager;
    public WorkflowRepeatableReadTransactionPlugin(DataSource source,PlatformTransactionManager manager){ownerSource=unwrap(Objects.requireNonNull(source));ownerManager=Objects.requireNonNull(manager);}
    private static DataSource unwrap(DataSource source){while(source instanceof DelegatingDataSource delegated){var target=delegated.getTargetDataSource();if(target==null||target==source)throw new IllegalStateException("Native workflow datasource ownership unavailable");source=target;}return source;}
    private static PlatformTransactionManager unwrapManager(PlatformTransactionManager manager){while(manager instanceof RepeatableReadManager wrapped)manager=wrapped.delegate;return manager;}
    @Override public void preInit(ProcessEngineConfigurationImpl configuration) {
        if(!(configuration instanceof SpringTransactionsProcessEngineConfiguration spring))
            throw new IllegalStateException("PBAC workflow requires Spring-owned engine transactions");
        var current=Objects.requireNonNull(spring.getTransactionManager(),"Engine transaction manager required");
        if(unwrap(Objects.requireNonNull(spring.getDataSource(),"Engine datasource required"))!=ownerSource || unwrapManager(current)!=unwrapManager(ownerManager))
            throw new IllegalStateException("Native workflow engine and business commands must share the same datasource and transaction manager");
        if(!(current instanceof RepeatableReadManager))spring.setTransactionManager(new RepeatableReadManager(current));
    }
    static final class RepeatableReadManager implements PlatformTransactionManager {
        private final PlatformTransactionManager delegate;
        RepeatableReadManager(PlatformTransactionManager delegate){this.delegate=Objects.requireNonNull(delegate);}
        @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
            var explicit=new DefaultTransactionDefinition(definition==null?TransactionDefinition.withDefaults():definition);
            if(explicit.getIsolationLevel()==TransactionDefinition.ISOLATION_DEFAULT)explicit.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            return delegate.getTransaction(explicit);
        }
        @Override public void commit(TransactionStatus status){delegate.commit(status);}
        @Override public void rollback(TransactionStatus status){delegate.rollback(status);}
    }
}
