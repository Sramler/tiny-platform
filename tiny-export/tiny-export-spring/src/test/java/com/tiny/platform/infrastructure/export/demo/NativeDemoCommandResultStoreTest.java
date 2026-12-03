package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoCommandResultStoreTest {
    final Instant now=Instant.parse("2026-11-10T00:00:00Z");final UUID command=UUID.fromString("12345678-1234-1234-1234-123456789abc"),preview=UUID.randomUUID();
    JdbcTemplate jdbc;NativeDemoUsageAuthority.Context context;JdbcNativeDemoPreparedCommands store;JdbcNativeDemoUsageRows rows;
    final String input="{\"definition\":{\"productCode\":\"OWNED\"},\"reservedId\":\"41\",\"verb\":\"create\"}";
    @BeforeEach void setup()throws Exception{
        jdbc=mock(JdbcTemplate.class);context=mock(NativeDemoUsageAuthority.Context.class);set(context,"actor",7L);set(context,"platformScope",true);
        store=new JdbcNativeDemoPreparedCommands(mock(DataSource.class),new ObjectMapper(),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC);set(store,"jdbc",jdbc);
        rows=new JdbcNativeDemoUsageRows(mock(DataSource.class),new ObjectMapper(),mock(NativeDemoUsageAuthority.class),ignored->fail("No mutation audit for a result read"));set(rows,"jdbc",jdbc);
        var factor=new CredentialRealmProof(7,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(10),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
        VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(7,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(300),now.plusSeconds(300),List.of(factor),VerifiedCredentialContext.Kind.REQUEST));
        TransactionSynchronizationManager.setActualTransactionActive(true);TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }
    @AfterEach void clear(){VerifiedCredentialContext.clear();TransactionSynchronizationManager.setCurrentTransactionIsolationLevel(null);TransactionSynchronizationManager.setActualTransactionActive(false);}
    static void set(Object object,String name,Object value)throws Exception{var field=object.getClass().getDeclaredField(name);field.setAccessible(true);field.set(object,value);}
    Map<String,Object> prepared()throws Exception{var row=new HashMap<String,Object>();row.put("id",preview.toString());row.put("subject_id",7L);row.put("scope_type","PLATFORM");row.put("scope_id",null);row.put("scope_key","PLATFORM");row.put("command_id",command.toString());row.put("verb","create");row.put("status","READY");row.put("input_document",input);row.put("input_hash",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8))));row.put("source_hash","original-source");row.put("expires_at",LocalDateTime.ofInstant(now.minusSeconds(1),ZoneOffset.UTC));return row;}
    void returned(Map<String,Object> row){when(jdbc.queryForList(anyString(),eq("PLATFORM"),eq(7L),eq(command.toString()))).thenReturn(List.of(row));}
    @Test void resultUsesExactOwnerCurrentLockAndDoesNotLoadTheExpiredExecutionProof()throws Exception{
        returned(prepared());var held=store.resultHeld(context,"create",command).orElseThrow();assertTrue(store.executionExpired(held));assertEquals("original-source",held.sourceHash());assertEquals("41",held.prepared().input().get("reservedId"));
        verify(jdbc).queryForList("SELECT * FROM native_demo_usage_prepared_command WHERE scope_key=? AND subject_id=? AND command_id=? FOR SHARE","PLATFORM",7L,command.toString());verifyNoInteractions(context);verify(jdbc,never()).update(anyString(),any(Object[].class));
    }
    @Test void wrongOwnerScopeVerbOrInputDigestCannotProvideAResult()throws Exception{
        for(var change:List.of(Map.entry("subject_id",8L),Map.entry("scope_type","TENANT"),Map.entry("scope_key","TENANT:11"),Map.entry("command_id",UUID.randomUUID().toString()),Map.entry("verb","update"),Map.entry("input_hash","b".repeat(64)))){var row=prepared();row.put(change.getKey(),change.getValue());returned(row);assertThrows(AccessDeniedException.class,()->store.resultHeld(context,"create",command));}
    }
    @Test void currentLockAbsenceIsOnlyAbsenceNotATerminalResult(){when(jdbc.queryForList(anyString(),eq("PLATFORM"),eq(7L),eq(command.toString()))).thenReturn(List.of());assertTrue(store.resultHeld(context,"create",command).isEmpty());}
    @Test void newPreparationLocksTheCommandAndChecksCapacityBeforeResolvingTheTarget() {
        String budget = "SELECT id FROM native_demo_usage_prepared_budget WHERE id=1 FOR UPDATE";
        String commandLock = "SELECT id,input_hash FROM native_demo_usage_prepared_command WHERE scope_key=? AND subject_id=? AND command_id=? FOR UPDATE";
        String globalCapacity = "SELECT COUNT(*) FROM native_demo_usage_prepared_command WHERE status='READY' AND expires_at>? FOR SHARE";
        when(jdbc.queryForList(budget)).thenReturn(List.of(Map.of("id", 1L)));
        when(jdbc.queryForList(commandLock, "PLATFORM", 7L, command.toString())).thenReturn(List.of());
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(0L);
        var expected = new com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation.Expected("7", "PLATFORM", null);
        var intent = new com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation.Intent(command, "update", Map.of(), expected);
        var stop = new AccessDeniedException("target declined");
        assertSame(stop, assertThrows(AccessDeniedException.class, () -> store.prepare(context, intent, held -> {
            var order = inOrder(jdbc);
            order.verify(jdbc).queryForList(budget);
            order.verify(jdbc).queryForList(commandLock, "PLATFORM", 7L, command.toString());
            order.verify(jdbc).queryForObject(eq(globalCapacity), eq(Long.class), any(java.time.LocalDateTime.class));
            throw stop;
        }, ignored -> fail("A rejected target must not call the plan deadline"))));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
    @Test void expiryBoundaryIsExclusiveAndNeverChangesThePreparedRecord(){for(long offset:new long[]{-1,0,1}){var held=new JdbcNativeDemoPreparedCommands.ResultHeld(new JdbcNativeDemoPreparedCommands.Held(preview,command,"create",Map.of(),false,null,now.plusSeconds(offset)),"source");assertEquals(offset<=0,store.executionExpired(held));}verifyNoInteractions(jdbc);}
    Map<String,Object> receipt(){return new HashMap<>(Map.of("verb","create","source_hash","original-source","result_revision",1L,"affected_ids","[\"41\"]","result_document","[{\"id\":\"41\",\"afterRevision\":\"1\",\"after\":{\"apiKey\":\"do-not-return\"}}]"));}
    @Test void receiptUsesCurrentReadAndProjectsNoStoredDefinition(){returned(receipt());var result=rows.commandResultHeld(context,command,"create","original-source").orElseThrow();assertEquals(List.of("41"),result.affectedIds());assertEquals("1",result.resultRevision());assertFalse(new ObjectMapper().writeValueAsString(result).contains("do-not-return"));verify(jdbc).queryForList("SELECT verb,source_hash,result_revision,affected_ids,result_document FROM native_demo_usage_command_receipt WHERE scope_key=? AND actor_id=? AND command_id=? FOR SHARE","PLATFORM",7L,command.toString());verifyNoInteractions(context);}
    @Test void receiptCrossRecordMismatchFailsClosed(){for(var change:List.of(Map.entry("source_hash","other"),Map.entry("verb","update"),Map.entry("affected_ids","[\"42\"]"),Map.entry("result_revision",2L))){var row=receipt();row.put(change.getKey(),change.getValue());returned(row);assertThrows(RuntimeException.class,()->rows.commandResultHeld(context,command,"create","original-source"));}}
}
