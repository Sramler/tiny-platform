package com.tiny.platform.infrastructure.export.demo;

import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoDispatchLockedPhaseTest {
    @Test void cleanupGateIsIndependentAndStillChecksExactCurrentRevision(){
        try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
            if(call.getMethod().getName().equals("queryForList")){
                String query=call.getArgument(0);assertTrue(query.contains("id=? AND revision=?"));
                assertTrue(query.contains("cleanup_state IN ('READY','RETRY')"));assertTrue(query.contains("cleanup_next_at<=?"));
                assertFalse(query.contains("dispatch_state"));assertTrue(query.endsWith("FOR UPDATE"));return List.of();
            }return RETURNS_DEFAULTS.answer(call);
        }))){
            var store=new JdbcNativeDemoGenerationStore(mock(DataSource.class),new ObjectMapper(),clock,ZoneOffset.UTC);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try{assertThrows(IllegalStateException.class,()->store.requireCleanupReadyHeld(state("FAILED")));}
            finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        }
    }
    private final UUID id=UUID.randomUUID(),owner=UUID.randomUUID();
    private final Clock clock=Clock.fixed(Instant.parse("2026-11-17T00:00:00Z"),ZoneOffset.UTC);
    private JdbcNativeDemoGenerationStore.State state(String status){
        return new JdbcNativeDemoGenerationStore.State(id,UUID.randomUUID(),1,"PLATFORM",null,"input","definition",null,0,status,4,UUID.randomUUID(),clock.instant().plusSeconds(60),status.equals("PENDING")?null:owner,status.equals("PENDING")?0:1,clock.instant().plusSeconds(30));
    }
    @Test void claimRejectsCurrentBlockEvenWhenCandidateWasPreviouslyReady(){
        refusesPhase("PENDING",store->store.claim(id,owner));
    }
    @Test void batchAndPublishLeaseRejectCurrentBlockBeforeMutation(){
        refusesPhase("RUNNING",store->store.requireLease(id,owner,1));
    }
    private void refusesPhase(String status,java.util.function.Consumer<JdbcNativeDemoGenerationStore> phase){
        try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
            if(call.getMethod().getName().equals("queryForList"))return List.of();
            if(call.getMethod().getName().equals("update"))fail("Blocked current phase must not mutate");
            return RETURNS_DEFAULTS.answer(call);
        }))){
            var store=spy(new JdbcNativeDemoGenerationStore(mock(DataSource.class),new ObjectMapper(),clock,ZoneOffset.UTC));
            doReturn(state(status)).when(store).lock(id);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try{assertThrows(IllegalStateException.class,()->phase.accept(store));}
            finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
            verify(store).requireDispatchReadyHeld(any());
        }
    }
    @Test void currentEligibilityIsExactLockedAndUsesCurrentClock(){
        var current=state("RUNNING");
        try(var sql=mockConstruction(JdbcTemplate.class,withSettings().defaultAnswer(call->{
            if(call.getMethod().getName().equals("queryForList")){
                String query=call.getArgument(0);
                assertTrue(query.contains("id=? AND revision=?"));
                assertTrue(query.contains("dispatch_state IN ('READY','RETRY')"));
                assertTrue(query.contains("dispatch_next_at<=?"));assertTrue(query.endsWith("FOR UPDATE"));
                assertEquals(id.toString(),call.getArgument(2));assertEquals(4L,((Number)call.getArgument(3)).longValue());
                assertEquals(LocalDateTime.ofInstant(clock.instant(),ZoneOffset.UTC),call.getArgument(4));
                return List.of(id.toString());
            }
            return RETURNS_DEFAULTS.answer(call);
        }))){
            var store=new JdbcNativeDemoGenerationStore(mock(DataSource.class),new ObjectMapper(),clock,ZoneOffset.UTC);
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try{assertDoesNotThrow(()->store.requireDispatchReadyHeld(current));}
            finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        }
    }
    @Test void dispatchEligibilityCannotRunOutsideBusinessTransaction(){
        try(var sql=mockConstruction(JdbcTemplate.class)){
            var store=new JdbcNativeDemoGenerationStore(mock(DataSource.class),new ObjectMapper(),clock,ZoneOffset.UTC);
            assertThrows(IllegalStateException.class,()->store.requireDispatchReadyHeld(state("PENDING")));
            verify(sql.constructed().getFirst(),never()).queryForList(anyString(),eq(String.class),any(Object[].class));
        }
    }
}
