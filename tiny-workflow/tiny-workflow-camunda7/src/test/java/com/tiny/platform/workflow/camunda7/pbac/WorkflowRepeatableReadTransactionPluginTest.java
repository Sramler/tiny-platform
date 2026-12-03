package com.tiny.platform.workflow.camunda7.pbac;

import javax.sql.DataSource;
import java.sql.Connection;
import org.camunda.bpm.engine.impl.cfg.StandaloneProcessEngineConfiguration;
import org.camunda.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkflowRepeatableReadTransactionPluginTest {
    @Test void defaultIsolationBecomesExplicitRepeatableReadAndKeepsTransactionContract(){
        var delegate=mock(PlatformTransactionManager.class);var manager=new WorkflowRepeatableReadTransactionPlugin.RepeatableReadManager(delegate);
        var definition=new DefaultTransactionDefinition();definition.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        definition.setTimeout(17);definition.setReadOnly(true);definition.setName("native-engine-job");var status=mock(TransactionStatus.class);
        when(delegate.getTransaction(any())).thenReturn(status);assertThat(manager.getTransaction(definition)).isSameAs(status);
        var captured=ArgumentCaptor.forClass(TransactionDefinition.class);verify(delegate).getTransaction(captured.capture());
        var actual=captured.getValue();assertThat(actual.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThat(actual.getPropagationBehavior()).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);assertThat(actual.getTimeout()).isEqualTo(17);
        assertThat(actual.isReadOnly()).isTrue();assertThat(actual.getName()).isEqualTo("native-engine-job");assertThat(definition.getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_DEFAULT);
        manager.commit(status);verify(delegate).commit(status);manager.rollback(status);verify(delegate).rollback(status);
    }
    @Test void explicitIsolationRemainsExplicitRatherThanSilentlyChangingCallerContract(){
        var delegate=mock(PlatformTransactionManager.class);var manager=new WorkflowRepeatableReadTransactionPlugin.RepeatableReadManager(delegate);
        var definition=new DefaultTransactionDefinition();definition.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);manager.getTransaction(definition);
        var captured=ArgumentCaptor.forClass(TransactionDefinition.class);verify(delegate).getTransaction(captured.capture());assertThat(captured.getValue().getIsolationLevel()).isEqualTo(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    @Test void wrappingIsIdempotentAndStandaloneEngineCannotBypassSpringTransactionOwnership(){
        var source=mock(DataSource.class);var owner=mock(PlatformTransactionManager.class);var spring=new SpringProcessEngineConfiguration();spring.setDataSource(source);spring.setTransactionManager(owner);var plugin=new WorkflowRepeatableReadTransactionPlugin(source,owner);
        plugin.preInit(spring);var first=spring.getTransactionManager();plugin.preInit(spring);assertThat(spring.getTransactionManager()).isSameAs(first);
        assertThatThrownBy(()->plugin.preInit(new StandaloneProcessEngineConfiguration())).isInstanceOf(IllegalStateException.class);
    }
    @Test void joinedDefaultOuterTransactionIsNotFalselyUpgraded()throws Exception{
        var source=mock(DataSource.class);var connection=mock(Connection.class);when(source.getConnection()).thenReturn(connection);when(connection.getAutoCommit()).thenReturn(true);
        var real=new DataSourceTransactionManager(source);var outer=real.getTransaction(new DefaultTransactionDefinition());
        try {
            assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isNull();
            var wrapped=new WorkflowRepeatableReadTransactionPlugin.RepeatableReadManager(real);var inner=wrapped.getTransaction(new DefaultTransactionDefinition());
            try {assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isNull();assertThat(inner.isNewTransaction()).isFalse();}
            finally {wrapped.commit(inner);}
        } finally {real.rollback(outer);}
    }
    @Test void anotherTransactionManagerOrDatasourceCannotCommitTheBusinessOwnersConnection(){
        var source=mock(DataSource.class);var owner=mock(PlatformTransactionManager.class);var configuration=new SpringProcessEngineConfiguration();configuration.setDataSource(source);configuration.setTransactionManager(mock(PlatformTransactionManager.class));
        var plugin=new WorkflowRepeatableReadTransactionPlugin(source,owner);assertThatThrownBy(()->plugin.preInit(configuration)).isInstanceOf(IllegalStateException.class).hasMessageContaining("share the same");
        configuration.setTransactionManager(owner);configuration.setDataSource(mock(DataSource.class));assertThatThrownBy(()->plugin.preInit(configuration)).isInstanceOf(IllegalStateException.class).hasMessageContaining("share the same");
    }

}
