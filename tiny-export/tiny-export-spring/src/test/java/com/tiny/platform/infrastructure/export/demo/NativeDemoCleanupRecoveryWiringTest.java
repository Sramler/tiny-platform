package com.tiny.platform.infrastructure.export.demo;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoCleanupRecoveryWiringTest {
    @Test void wrongTransactionDataSourceFailsBeforeAnyConnectionOrMutation(){
        var first=mock(DataSource.class);var second=mock(DataSource.class);
        var manager=new DataSourceTransactionManager(second);
        assertThrows(IllegalArgumentException.class,()->NativeDemoCleanupRecoveryMaintenance.requireWiring(first,manager,value->{}));
        verifyNoInteractions(first,second);
    }
    @Test void unproxiedAndWrongAuditManagerFailClosed(){
        var source=mock(DataSource.class);var manager=new DataSourceTransactionManager(source);
        assertThrows(IllegalArgumentException.class,()->NativeDemoCleanupRecoveryMaintenance.requireWiring(source,manager,new Audit(source,manager)));
        var other=new DataSourceTransactionManager(mock(DataSource.class));
        var proxy=proxy(new Audit(source,other),other);
        assertThrows(IllegalArgumentException.class,()->NativeDemoCleanupRecoveryMaintenance.requireWiring(source,manager,proxy));verifyNoInteractions(source);
    }
    @Test void actualMandatorySameSourceProxyIsAccepted(){
        var source=mock(DataSource.class);var manager=new DataSourceTransactionManager(source);
        assertDoesNotThrow(()->NativeDemoCleanupRecoveryMaintenance.requireWiring(source,manager,proxy(new Audit(source,manager),manager)));
        verifyNoInteractions(source);
    }
    @Test void recoveryDeadlineIsFixedAndBoundedWithoutExtendingExpiredInput(){
        var now=Instant.parse("2026-11-17T10:00:00Z");
        assertEquals(now.plusSeconds(10),JdbcNativeDemoGenerationCleanup.recoveryDeadline(now,now.plusSeconds(100)));
        assertEquals(now.plusSeconds(3),JdbcNativeDemoGenerationCleanup.recoveryDeadline(now,now.plusSeconds(3)));
        assertThrows(org.springframework.security.access.AccessDeniedException.class,()->JdbcNativeDemoGenerationCleanup.recoveryDeadline(now,now));
    }
    private NativeDemoCleanupRecoveryMaintenance.BoundAudit proxy(Audit target,PlatformTransactionManager manager){
        var factory=new ProxyFactory(target);factory.setProxyTargetClass(true);
        var interceptor=new TransactionInterceptor();interceptor.setTransactionManager(manager);interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());factory.addAdvice(interceptor);
        return (NativeDemoCleanupRecoveryMaintenance.BoundAudit)factory.getProxy();
    }
    public static class Audit implements NativeDemoCleanupRecoveryMaintenance.BoundAudit {
        private final DataSource source;private final PlatformTransactionManager manager;
        Audit(DataSource source,PlatformTransactionManager manager){this.source=source;this.manager=manager;}
        public DataSource dataSource(){return source;}public PlatformTransactionManager transactionManager(){return manager;}
        @Transactional(propagation=Propagation.MANDATORY) public void accept(List<PbacExecutionService.AuditRecord> records){}
    }
}
