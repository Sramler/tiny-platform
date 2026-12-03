package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.infrastructure.export.core.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Result recovery is read-only and independent of the expired execution proof. */
class NativeDemoCommandResultTest {
    final UUID command=UUID.fromString("12345678-1234-1234-1234-123456789abc"), preview=UUID.randomUUID();
    NativeDemoUsageAuthority authority; NativeDemoUsageAuthority.Context context; JdbcNativeDemoUsageRows rows;
    JdbcNativeDemoPreparedCommands prepared; JdbcNativeDemoConfirmation service; JdbcNativeDemoConfirmation.Generation generation;
    JdbcNativeDemoUsageRows.RowState current;
    @BeforeEach void setup(){
        authority=mock(NativeDemoUsageAuthority.class);context=mock(NativeDemoUsageAuthority.Context.class);
        rows=mock(JdbcNativeDemoUsageRows.class);prepared=mock(JdbcNativeDemoPreparedCommands.class);generation=mock(JdbcNativeDemoConfirmation.Generation.class);
        when(authority.execute(anySet(),any())).thenAnswer(call->((Function<NativeDemoUsageAuthority.Context,Object>)call.getArgument(1)).apply(context));
        service=new JdbcNativeDemoConfirmation(authority,rows,prepared,generation);
        current=new JdbcNativeDemoUsageRows.RowState(41,9,null,null,"current",null,null);
        when(rows.lockPublishedResult(context,41)).thenReturn(Optional.of(current));when(rows.facts(context,current,null)).thenReturn(Map.of());
    }
    JdbcNativeDemoPreparedCommands.ResultHeld original(String verb,boolean consumed){
        Map<String,Object> input=verb.equals("create")?Map.of("verb",verb,"reservedId","41","definition",createDefinition())
            :Map.of("verb",verb,"id","41","expectedRevision","1","definition",Map.of("description","original"));
        var value=new JdbcNativeDemoPreparedCommands.ResultHeld(new JdbcNativeDemoPreparedCommands.Held(preview,command,verb,input,consumed,consumed?"result":null,Instant.EPOCH),"original-source");
        when(prepared.resultHeld(context,verb,command)).thenReturn(Optional.of(value));
        when(rows.commandResultHeld(context,command,verb,"original-source")).thenReturn(Optional.empty());
        return value;
    }
    static Map<String,Object> createDefinition(){var values=new LinkedHashMap<String,Object>();values.put("usageDate","2026-11-10");values.put("productCode","OWNED");values.put("productName","Result test");values.put("planTier","BASIC");values.put("unit","COUNT");values.put("usageQty",1);values.put("unitPrice",1);values.put("amount",1);values.put("currency","CNY");values.put("billable",true);values.put("status","UNBILLED");return values;}
    NativeDemoUsageCommands.Receipt applied(String verb){var receipt=new NativeDemoUsageCommands.Receipt(command.toString(),verb.equals("create")?"1":"2",List.of("41"));var held=original(verb,true);when(rows.commandResultHeld(context,command,verb,"original-source")).thenReturn(Optional.of(receipt));when(prepared.consumedResult(held)).thenReturn(new NativeDemoUsageConfirmation.Committed(receipt,null));return receipt;}
    @Test void appliedHistoricalReceiptUsesCurrentRowEvenAfterLaterRevisionAndNeverReplays(){
        var receipt=applied("update");var result=service.result("update",command);
        assertEquals(NativeDemoUsageConfirmation.ResultStatus.APPLIED,result.status());assertEquals(receipt,result.mutation());assertEquals("2",result.mutation().resultRevision());
        var order=inOrder(prepared,rows,context);order.verify(prepared).resultHeld(context,"update",command);order.verify(rows).commandResultHeld(context,command,"update","original-source");order.verify(rows).lockPublishedResult(context,41);order.verify(rows).facts(context,current,null);order.verify(context).decide("update.result","41",Map.of());
        verify(authority).execute(eq(Set.of("update.result")),any());verify(rows,never()).updateHeld(any(),any());verify(rows,never()).createPreparedHeld(any(),any(),anyLong());verify(prepared,never()).consume(any(),any(),any());verifyNoInteractions(generation);
    }
    @Test void consumedCreateReturnsOnlyTheMatchingMinimalReceipt(){var receipt=applied("create");assertEquals(receipt,service.result("create",command).mutation());verify(context).decide("create.result","41",Map.of());}
    @Test void currentObjectCannotConfirmAnUpdateAtANewerRevision() {
        applied("update");
        var older = new JdbcNativeDemoUsageRows.RowState(41L, 1L, current.tenant(),
            current.definition(), current.sourceHash(), current.generationId(), current.leaseToken());
        when(rows.lockPublishedResult(context,41)).thenReturn(Optional.of(older));
        when(rows.facts(context, older, null)).thenReturn(Map.of());
        assertThrows(AccessDeniedException.class, () -> service.result("update", command));
        verify(context).decide("update.result", "41", Map.of());
    }
    @Test void deletedObjectOrCurrentPolicyDenialCannotBeReplacedByHistoricalFacts(){applied("create");when(rows.lockPublishedResult(context,41)).thenReturn(Optional.empty());assertThrows(AccessDeniedException.class,()->service.result("create",command));reset(rows,prepared);applied("update");when(rows.lockPublishedResult(context,41)).thenReturn(Optional.of(current));when(rows.facts(context,current,null)).thenReturn(Map.of());doThrow(new AccessDeniedException("revoked")).when(context).decide(anyString(),anyString(),anyMap());assertThrows(AccessDeniedException.class,()->service.result("update",command));}
    @Test void onlyReadyWithNoReceiptAndImmutableExpiryProvesFinalNotApplied(){var held=original("update",false);when(prepared.executionExpired(held)).thenReturn(false,true);assertEquals(NativeDemoUsageConfirmation.ResultStatus.UNKNOWN,service.result("update",command).status());assertEquals(NativeDemoUsageConfirmation.ResultStatus.NOT_APPLIED_FINAL,service.result("update",command).status());verify(context,times(2)).decide("update.result","41",Map.of());}
    @Test void missingPreparedIsNotProofOfFailure(){when(prepared.resultHeld(context,"create",command)).thenReturn(Optional.empty());assertThrows(AccessDeniedException.class,()->service.result("create",command));verifyNoInteractions(rows,context);}
    @Test void consumedWithoutReceiptAndReadyWithReceiptNeverBecomeFinalFailure(){var held=original("update",true);when(prepared.executionExpired(held)).thenReturn(true);assertEquals(NativeDemoUsageConfirmation.ResultStatus.UNKNOWN,service.result("update",command).status());original("update",false);when(rows.commandResultHeld(context,command,"update","original-source")).thenReturn(Optional.of(new NativeDemoUsageCommands.Receipt(command.toString(),"2",List.of("41"))));assertEquals(NativeDemoUsageConfirmation.ResultStatus.UNKNOWN,service.result("update",command).status());}
    @Test void mismatchedConsumedResultOrTargetCannotBeReportedApplied(){var good=applied("create");var held=prepared.resultHeld(context,"create",command).orElseThrow();when(prepared.consumedResult(held)).thenReturn(new NativeDemoUsageConfirmation.Committed(new NativeDemoUsageCommands.Receipt(command.toString(),"1",List.of("42")),null));assertThrows(AccessDeniedException.class,()->service.result("create",command));when(prepared.consumedResult(held)).thenReturn(new NativeDemoUsageConfirmation.Committed(good,null));when(rows.commandResultHeld(context,command,"create","original-source")).thenReturn(Optional.of(new NativeDemoUsageCommands.Receipt(command.toString(),"2",List.of("41"))));assertThrows(AccessDeniedException.class,()->service.result("create",command));}
    @Test void readyCreateChecksOriginalProposedObjectThroughCurrentPolicy(){var held=original("create",false);when(rows.lockPublishedResult(context,41)).thenReturn(Optional.empty());when(rows.facts(eq(context),isNull(),any(NativeDemoUsageDefinition.class),eq(41L))).thenAnswer(call->{NativeDemoUsageDefinition definition=call.getArgument(2);assertEquals("OWNED",definition.values().get("productCode"));assertEquals(LocalDate.parse("2026-11-10"),definition.values().get("usageDate"));assertEquals(36,definition.values().size());return Map.of();});when(prepared.executionExpired(held)).thenReturn(true);assertEquals(NativeDemoUsageConfirmation.ResultStatus.NOT_APPLIED_FINAL,service.result("create",command).status());verify(context).decide("create.result","41",Map.of());}
    @Test void resultProtocolDoesNotAdmitOtherMutationVerbs(){for(String verb:List.of("delete","clear","generate","read"))assertThrows(IllegalArgumentException.class,()->service.result(verb,command));verifyNoInteractions(authority,rows,prepared);}
}
