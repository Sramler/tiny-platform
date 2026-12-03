package com.tiny.platform.infrastructure.scheduling.delegation;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class SchedulingDelegatedExecutionTest {
    private final DelegationAuthority authority=mock(DelegationAuthority.class);
    private final SchedulingExecutionLeaseStore leases=mock(SchedulingExecutionLeaseStore.class);
    private final SchedulingDelegatedExecution execution=new SchedulingDelegatedExecution(authority,leases);
    private final UUID id=UUID.randomUUID();
    private final List<DelegationAuthority.Binding> bindings=List.of(new DelegationAuthority.Binding(1,"TENANT",2L,"scheduling:task:execute","scheduling-execution","3","4","a".repeat(64)));
    private final SchedulingExecutionLease lease=new SchedulingExecutionLease(3,id,"service:scheduling","worker-a",5,Instant.now().plusSeconds(10),"a".repeat(64));
    @AfterEach void clear(){TransactionSynchronizationManager.clear();}
    @Test void failedOriginalSourceCheckCannotPublishBusinessResult(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        doThrow(new SecurityException("source revoked")).when(authority).revalidate(id,bindings,"service:scheduling",DelegationAuthority.Stage.FINAL_COMMIT);
        var published=new AtomicBoolean();
        var failure=assertThrows(SchedulingAuthorizationFailure.class,()->execution.complete(lease,bindings,()->published.set(true)));
        assertEquals(SchedulingAuthorizationFailure.Reason.ORIGINAL_AUTHORIZATION_REJECTED,failure.reason());
        assertFalse(published.get());verify(leases,never()).release(any());
    }
    @Test void supersededLeaseCannotReachPdpOrMutation(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        doThrow(new SecurityException("superseded")).when(leases).requireCurrent(lease);
        assertThrows(SecurityException.class,()->execution.complete(lease,bindings,()->fail("mutation must not run")));
        verifyNoInteractions(authority);
    }
    @Test void finalFenceIsCheckedAgainAfterMutationBeforeLeaseRelease(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        execution.complete(lease,bindings,()->{});
        verify(authority,times(2)).revalidate(id,bindings,"service:scheduling",DelegationAuthority.Stage.FINAL_COMMIT);
        verify(leases,times(2)).requireCurrent(lease);verify(leases).release(lease);
    }
    @Test void asynchronousCallbackCannotPerformUnfencedMutationWithoutTransaction(){
        assertThrows(IllegalStateException.class,()->execution.complete(lease,bindings,()->fail("mutation must not run")));
        verifyNoInteractions(authority,leases);
    }
    @Test void ordinaryProgrammingOrDatabaseFailureIsNotClassifiedAsAuthorizationDenial(){
        TransactionSynchronizationManager.setActualTransactionActive(true);
        for(RuntimeException failure:List.of(new IllegalStateException("Delegation expired"),
                new org.springframework.dao.TransientDataAccessResourceException("temporary database failure"),
                new org.springframework.security.access.AccessDeniedException("wrapped infrastructure",new org.springframework.dao.TransientDataAccessResourceException("temporary")))) {
            doThrow(failure).when(authority).revalidate(id,bindings,"service:scheduling",DelegationAuthority.Stage.FINAL_COMMIT);
            assertSame(failure,assertThrows(RuntimeException.class,()->execution.complete(lease,bindings,()->fail("mutation must not run"))));
        }
        verify(leases,never()).release(any());
    }
}
