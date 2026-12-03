package com.tiny.platform.infrastructure.export.demo;
import java.time.*;import java.util.*;import javax.sql.DataSource;
import org.junit.jupiter.api.*;import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import static org.junit.jupiter.api.Assertions.*;import static org.mockito.Mockito.*;
class NativeDemoGenerationCleanupStatusTest {
 final UUID job=UUID.randomUUID();final Instant now=Instant.parse("2026-11-17T10:00:00Z");final JdbcTemplate jdbc=mock(JdbcTemplate.class);JdbcNativeDemoGenerationStore store;
 @BeforeEach void setup()throws Exception{store=new JdbcNativeDemoGenerationStore(mock(DataSource.class),new ObjectMapper(),Clock.fixed(now,ZoneOffset.UTC),ZoneOffset.UTC);var field=store.getClass().getDeclaredField("jdbc");field.setAccessible(true);field.set(store,jdbc);TransactionSynchronizationManager.setActualTransactionActive(true);
  when(jdbc.queryForMap(anyString(),any(Object[].class))).thenReturn(Map.of("dispatch_state","BLOCKED","dispatch_revision",4L,"dispatch_reason","ORIGINAL_AUTHORIZATION_REJECTED","cleanup_state","RETRY","cleanup_revision",8L,"cleanup_reason","TRANSIENT_EXECUTION_FAILURE"));
 }
 @AfterEach void clear(){TransactionSynchronizationManager.setActualTransactionActive(false);}
 @Test void terminalPrivateRowsAreCountedByExactGenerationWithCurrentRead(){when(jdbc.queryForObject(anyString(),eq(Long.class),eq(job.toString()))).thenAnswer(call->{assertEquals("SELECT COUNT(*) FROM demo_export_usage WHERE generation_id=? FOR SHARE",call.getArgument(0));return 2L;});
  for(String phase:List.of("FAILED","EXPIRED")){var result=store.diagnosticReceipt(state(phase));assertEquals(2L,result.privateRowsRemaining());assertEquals("RETRY",result.cleanupState());assertEquals("8",result.cleanupRevision());assertEquals("TRANSIENT_EXECUTION_FAILURE",result.cleanupReason());assertEquals("BLOCKED",result.dispatchState());}
 }
 @Test void publishedAndActiveRowsAreNotMisrepresentedAsPrivate(){for(String phase:List.of("PENDING","RUNNING","PUBLISHED"))assertNull(store.diagnosticReceipt(state(phase)).privateRowsRemaining());verify(jdbc,never()).queryForObject(anyString(),eq(Long.class),any(Object[].class));}
 @Test void unavailableOriginalDelegationCannotAdvertiseRetryAndJdbcTimestampIsReadable() {
  var retryAt = LocalDateTime.ofInstant(now.plusSeconds(5), ZoneOffset.UTC);
  when(jdbc.queryForMap(anyString(),any(Object[].class))).thenReturn(Map.of(
      "dispatch_state","BLOCKED","dispatch_revision",4L,"dispatch_reason","ORIGINAL_DELEGATION_NOT_FOUND",
      "cleanup_state","RETRY","cleanup_revision",8L,"cleanup_next_at",java.sql.Timestamp.valueOf(retryAt)));
  var receipt=store.diagnosticReceipt(state("PENDING"));
  assertFalse(receipt.retryEligible());
  assertEquals(now.plusSeconds(5),receipt.cleanupNextAt());
 }
 @Test void zeroCountIsPositiveCleanupEvidence(){when(jdbc.queryForObject(anyString(),eq(Long.class),eq(job.toString()))).thenReturn(0L);assertEquals(0L,store.diagnosticReceipt(state("FAILED")).privateRowsRemaining());}
 @Test void dtoRejectsPrivateCountForPublishedRows(){assertThrows(IllegalArgumentException.class,()->new NativeDemoUsageCommands.GenerationSubmitted(job,"1","PUBLISHED",2,2,now,null,null,null,null,false,null,null,null,null,0L));}
 private JdbcNativeDemoGenerationStore.State state(String phase){var plan=new NativeDemoGenerationPlan(new NativeDemoUsageCommands.Generate(UUID.randomUUID(),LocalDate.of(2026,11,17),1,2,"TEST-CLEANUP"),100,new ObjectMapper());return new JdbcNativeDemoGenerationStore.State(job,UUID.randomUUID(),7,"PLATFORM",null,plan.inputHash(),NativeDemoGenerationPlan.definitionHash(),plan,2,phase,1,UUID.randomUUID(),now.plusSeconds(60),null,0,null);}
}
