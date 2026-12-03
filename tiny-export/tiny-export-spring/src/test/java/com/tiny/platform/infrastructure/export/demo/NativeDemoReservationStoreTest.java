package com.tiny.platform.infrastructure.export.demo;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class NativeDemoReservationStoreTest {
    final UUID job=UUID.randomUUID();final Instant now=Instant.parse("2026-11-17T10:00:00Z");
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    JdbcNativeDemoGenerationStore store;
    @BeforeEach void setup()throws Exception{store=new JdbcNativeDemoGenerationStore(mock(DataSource.class),new ObjectMapper(),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC);var f=store.getClass().getDeclaredField("jdbc");f.setAccessible(true);f.set(store,jdbc);TransactionSynchronizationManager.setActualTransactionActive(true);}
    @AfterEach void clear(){TransactionSynchronizationManager.setActualTransactionActive(false);}
    @Test void cancellationRejectsSubmittedOrPhysicallyClaimedPlanWithoutWriting(){
        assertThrows(AccessDeniedException.class,()->store.cancelReservation(state("PENDING",0,UUID.randomUUID(),null,0)));
        assertThrows(AccessDeniedException.class,()->store.cancelReservation(state("PREPARING",1,null,null,0)));
        assertThrows(AccessDeniedException.class,()->store.cancelReservation(state("PREPARING",0,null,UUID.randomUUID(),1)));
        verifyNoInteractions(jdbc);
    }
    @Test void hiddenPhysicalRowsPreventCancellation(){
        when(jdbc.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(1L);
        assertThrows(IllegalStateException.class,()->store.cancelReservation(state("PREPARING",0,null,null,0)));
        verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void cancellationUsesExactUnsubmittedRevisionCasAndDoesNotDeleteAuditOrPreview(){
        when(jdbc.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(0L);
        when(jdbc.update(anyString(),any(Object[].class))).thenAnswer(call->{String sql=call.getArgument(0);assertTrue(sql.startsWith("UPDATE native_demo_usage_generation SET status='CANCELLED',revision=revision+1"));assertTrue(sql.contains("id=? AND revision=? AND status='PREPARING' AND delegation_id IS NULL AND staged_rows=0 AND lease_token=0 AND lease_owner IS NULL"));return 1;});
        store.cancelReservation(state("PREPARING",0,null,null,0));verify(jdbc,times(1)).update(anyString(),any(Object[].class));
    }
    @Test void staleCancellationCasFailsOwningCommand(){
        when(jdbc.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(0L);when(jdbc.update(anyString(),any(Object[].class))).thenReturn(0);
        assertThrows(IllegalStateException.class,()->store.cancelReservation(state("PREPARING",0,null,null,0)));
    }
    private JdbcNativeDemoGenerationStore.State state(String status,long staged,UUID delegation,UUID owner,long epoch){return new JdbcNativeDemoGenerationStore.State(job,UUID.randomUUID(),7,"PLATFORM",null,"a".repeat(64),"b".repeat(64),null,staged,status,3,delegation,null,owner,epoch,null);}
}
