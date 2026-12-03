package com.tiny.platform.infrastructure.auth.resource.pbac;
import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.model.CarrierKind;
import com.tiny.platform.accesscontrol.domain.pbac.*;
import com.tiny.platform.accesscontrol.spring.pbac.CurrentResourceActor;
import com.tiny.platform.accesscontrol.infrastructure.jpa.pbac.JdbcPolicyReleaseStore;
import com.tiny.platform.identityaccess.infrastructure.jpa.pbac.JdbcPlatformRoleGrantFence;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.*;
import org.springframework.transaction.support.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
class CarrierSourceRejectionAuditTest {
    static class Transactions extends AbstractPlatformTransactionManager {
        int rolledBack;
        protected Object doGetTransaction(){return new Object();}
        protected void doBegin(Object tx,TransactionDefinition definition){}
        protected void doCommit(DefaultTransactionStatus status){fail("Rejected source cannot commit");}
        protected void doRollback(DefaultTransactionStatus status){rolledBack++;}
    }
    @Test void rejectsBeforeBusinessAndAuditsAuthenticatedSourceStageAfterRollback(){run(false,true);}
    @Test void auditFailureCannotPermitBusinessCallback(){run(true,true);}
    @Test void multiPointDeleteStillRejectsAndAuditsExactAction(){run(false,false);}
    void run(boolean failAudit,boolean requirements){
        String action=requirements?"access:ui-action:requirements:view":"access:ui-action:delete";
        var registry=com.tiny.platform.testsupport.OperationConfigurationFixture.load();
        var scope=new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform");
        var actor=new CurrentResourceActor(mock(Authentication.class),1481L,null,scope);
        var releases=mock(JdbcPolicyReleaseStore.class);var validated=mock(JdbcPolicyReleaseStore.ValidatedRelease.class);
        when(validated.release()).thenReturn(new PolicyRelease(17,List.of(),List.of()));
        when(validated.bundle()).thenReturn(mock(PolicyBundle.class));
        when(releases.readValidatedActiveForExecution(eq(registry),anySet())).thenReturn(validated);
        var tx=new Transactions();var records=new ArrayList<CarrierTransaction.SourceRejection>();
        try(var current=mockStatic(CurrentResourceActor.class);var fences=mockConstruction(JdbcPlatformRoleGrantFence.class,(fence,context)->
                when(fence.execute(eq(1481L),eq(action),any())).thenThrow(new JdbcPlatformRoleGrantFence.SourceRejected("No current platform authority source")))){
            current.when(()->CurrentResourceActor.require(anyString())).thenReturn(actor);
            var transaction=new CarrierTransaction(mock(DataSource.class),tx,releases,registry,Clock.systemUTC(),ZoneOffset.UTC,Duration.ofMinutes(5),record->{fail("Source rejection is not object PEP");},record->{
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());records.add(record);
                if(failAudit)throw new IllegalStateException("audit unavailable");
            });
            var error=assertThrows(RuntimeException.class,()->transaction.execute(CarrierKind.UI_ACTION,requirements,requirements?"view":"delete",context->{fail("Source rejection must precede business read/write");return null;}));
            if(failAudit)assertEquals("audit unavailable",error.getMessage());else assertInstanceOf(AccessDeniedException.class,error);
            assertEquals(1,tx.rolledBack);assertEquals(1,records.size());var record=records.getFirst();
            assertEquals(1481L,record.actor());assertEquals(scope,record.scope());assertEquals(17,record.policyEpoch());
            assertEquals(action,record.action());
            if(!requirements)assertTrue(registry.requireAction(action).executionPoints().size()>1);
        }
    }
}
