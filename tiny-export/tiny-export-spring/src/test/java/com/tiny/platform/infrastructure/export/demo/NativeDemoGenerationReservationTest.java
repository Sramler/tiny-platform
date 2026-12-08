package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.identityaccess.application.model.CredentialRealmProof;
import com.tiny.platform.infrastructure.export.core.NativeDemoUsageCommands;
import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeDemoGenerationReservationTest {
    final Instant now=Instant.parse("2026-11-17T10:00:00Z"),until=now.plusSeconds(900);
    final UUID job=UUID.randomUUID(),command=UUID.randomUUID();
    final ObjectMapper mapper=new ObjectMapper();
    final NativeDemoUsageCommands.Generate generate=new NativeDemoUsageCommands.Generate(command,LocalDate.of(2026,11,17),1,2,"TEST-RESERVATION");
    final NativeDemoGenerationPlan plan=new NativeDemoGenerationPlan(generate,100,mapper);
    final JdbcNativeDemoGenerationStore store=mock(JdbcNativeDemoGenerationStore.class);
    final JdbcNativeDemoUsageRows rows=mock(JdbcNativeDemoUsageRows.class);
    final NativeDemoGenerationResolver resolver=mock(NativeDemoGenerationResolver.class);
    final DelegationAuthority delegations=mock(DelegationAuthority.class);
    final NativeDemoUsageAuthority.Context context=mock(NativeDemoUsageAuthority.Context.class);
    @SuppressWarnings("unchecked") final Consumer<JdbcNativeDemoUsageRows.Mutation> audit=mock(Consumer.class);
    final JdbcNativeDemoGenerationSubmission submission=new JdbcNativeDemoGenerationSubmission(store,rows,resolver,delegations,mapper,audit);
    @BeforeEach void setup()throws Exception{
        set(context,"actor",7L);set(context,"platformScope",true);set(context,"deadline",now.plusSeconds(1800));
        set(context,"grants",List.of());set(context,"scope",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"));
        when(context.action("create")).thenReturn("test:demo:create");
        when(resolver.rowRange(any(),anyString())).thenReturn(new com.tiny.platform.core.oauth.security.DelegationResourceResolver.SourceRange("test:demo:create",new PolicyModel.Constant(true)));
        set(context,"release",new com.tiny.platform.accesscontrol.domain.pbac.PolicyRelease(17,List.of(),List.of()));
        when(context.sourceHash()).thenReturn("b".repeat(64));when(store.now()).thenReturn(now);
        when(resolver.plannedFacts(any(),anyBoolean(),anyLong())).thenReturn(Map.of());
        when(store.byCommand(command)).thenReturn(Optional.of(state("PREPARING")));
        when(store.lock(job)).thenReturn(state("PREPARING"));
        when(store.reservation(any())).thenReturn(Optional.of(new JdbcNativeDemoGenerationStore.Reservation(until,"a".repeat(64),16)));
        var factor=new CredentialRealmProof(7,1,1,new CredentialRealmProof.Realm(CredentialRealmProof.Kind.GLOBAL,null),"FACTOR_PASSWORD",now.minusSeconds(1),new CredentialRealmProof.VerificationOrigin("1",Instant.EPOCH,"PLATFORM",null,null,"1",Instant.EPOCH));
        VerifiedCredentialContext.bind(new VerifiedCredentialContext.Snapshot(7,null,"PLATFORM",null,"a".repeat(64),Instant.EPOCH,now.plusSeconds(1800),now.plusSeconds(1800),List.of(factor),VerifiedCredentialContext.Kind.REQUEST));
    }
    @AfterEach void clear(){VerifiedCredentialContext.clear();}
    @Test void explicitTargetOverridesDaysAndPreservesOldCommandHashes() {
        var id = UUID.fromString("00112233-4455-6677-8899-aabbccddeeff");
        var date = LocalDate.of(2026,12,5);
        var legacy = new NativeDemoGenerationPlan(new NativeDemoUsageCommands.Generate(id,date,1,2,"TEST"),100,mapper);
        assertEquals("39ee943bdbe8e164fec23f1f6d374dca32522e98c3f9b15743e742ff15f48a93",legacy.inputHash());
        var sameSize = new NativeDemoGenerationPlan(new NativeDemoUsageCommands.Generate(id,date,1,2,"TEST",2),100,mapper);
        assertNotEquals(legacy.inputHash(),sameSize.inputHash());
        var exact = new NativeDemoGenerationPlan(new NativeDemoUsageCommands.Generate(id,date,1,3000,"TEST",100_000),100,mapper);
        assertEquals(100_000,exact.expectedRows());
        assertEquals(100099,exact.lastId());
        assertEquals(date.plusDays(33),exact.definition(99_999).values().get("usageDate"));
        assertEquals(2,new NativeDemoUsageCommands.Generate(id,date,366,1000,"TEST",2).expectedRows());
        assertThrows(IllegalArgumentException.class, () -> new NativeDemoUsageCommands.Generate(id,date,1,2,"TEST",100_001));
        assertThrows(IllegalArgumentException.class, () -> new NativeDemoUsageCommands.Generate(id,date,1,2,"TEST",-1));
        assertThrows(IllegalArgumentException.class, () -> new NativeDemoUsageCommands.Generate(id,date,100,1001,"TEST"));
    }
    @Test void capacityUsesOneBoundedCurrentReadForBothLimits() throws Exception {
        var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var realStore = new JdbcNativeDemoGenerationStore(mock(javax.sql.DataSource.class), mapper,
            Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC);
        set(realStore, "jdbc", jdbc);
        when(jdbc.queryForList(contains("LIMIT 1024 FOR SHARE"), eq(Long.class), eq(LocalDateTime.ofInstant(now, ZoneOffset.UTC))))
            .thenReturn(Collections.nCopies(31, 7L), Collections.nCopies(32, 7L), Collections.nCopies(1024, 8L));
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertDoesNotThrow(() -> realStore.reserveCapacity(7L));
            assertThrows(IllegalStateException.class, () -> realStore.reserveCapacity(7L));
            assertThrows(IllegalStateException.class, () -> realStore.reserveCapacity(7L));
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }
    @Test void reservationReplayRetainsExactIdsAndExpiryWithoutIssuingExecutionProof(){
        var result=submission.reserveHeld(context,generate,until);
        assertEquals(job,result.plan().jobId());assertEquals("100",result.plan().firstRowId());assertEquals("101",result.plan().lastRowId());assertEquals(until,result.expiresAt());assertNull(result.preparation());
        assertEquals("a".repeat(64),result.sourceHash());assertEquals("16",result.releaseEpoch());
        verify(context).decide(eq("generate"),anyString(),any());verify(context,times(2)).decide(eq("create"),anyString(),any());
        var order = inOrder(store);
        order.verify(store).requireNoPreview(context, command);
        order.verify(store).byCommand(command);
        verifyNoInteractions(delegations,rows,audit);
    }
    @Test void existingExpiredPreviewCannotBeConvertedIntoReservation(){
        doThrow(new AccessDeniedException("Old preview exists")).when(store).requireNoPreview(context, command);
        assertThrows(AccessDeniedException.class,()->submission.reserveHeld(context,generate,until));verifyNoInteractions(delegations,rows,audit);
    }
    @Test void historicalPreparingRecordCannotAcquireReservationProvenance(){
        when(store.reservation(any())).thenReturn(Optional.empty());assertThrows(AccessDeniedException.class,()->submission.reserveHeld(context,generate,until));verifyNoInteractions(delegations,rows,audit);
    }
    @Test void inputOrExpiryChangeCannotReserveSameCommandAgain(){
        assertThrows(AccessDeniedException.class,()->submission.reserveHeld(context,generate,until.plusSeconds(1)));
        var changed=new NativeDemoUsageCommands.Generate(command,generate.firstDate(),1,1,generate.productCode());
        assertThrows(AccessDeniedException.class,()->submission.reserveHeld(context,changed,until));verifyNoInteractions(delegations,rows,audit);
    }
    @Test void deniedSecondRowRejectionEscapesOwningTransaction(){
        doThrow(new AccessDeniedException("Second planned row outside range")).when(context).decide(eq("create"),endsWith("/101"),any());
        assertThrows(AccessDeniedException.class,()->submission.reserveHeld(context,generate,until));verifyNoInteractions(delegations,audit);
    }
    @Test void firstPreparationRechecksCurrentAuthorizationWithoutReusingReservationSource(){
        var generateBinding=new DelegationAuthority.Binding(7,"PLATFORM",null,"test:demo:generate","native-demo-usage-dataset","generation/"+job,"1",plan.inputHash());
        var createBinding=new DelegationAuthority.Binding(7,"PLATFORM",null,"test:demo:create","native-demo-usage-row","generation/"+job+"/row/100","1",plan.inputHash());
        when(context.action("generate")).thenReturn("test:demo:generate");
        when(resolver.parent(any())).thenReturn(List.of(generateBinding,createBinding));
        when(resolver.resolve(any(),eq(DelegationAuthority.Stage.DISPATCH))).thenReturn(new com.tiny.platform.core.oauth.security.DelegationResourceResolver.Resource("point","id","1",plan.inputHash(),Map.of()));
        var result=submission.prepareHeld(context,generate);
        assertEquals(job.toString(),result.get("jobId"));assertEquals(until,submission.reservationDeadlineHeld(context,result));
        verify(context,atLeastOnce()).guard(until);verify(context).decide(eq("generate"),anyString(),any());verify(context).decide(eq("create"),anyString(),any());verifyNoInteractions(delegations,rows,audit);
    }
    @Test void expiredReservationCannotPrepareButCanBeReadAndCancelled(){
        when(store.now()).thenReturn(until);
        assertThrows(AccessDeniedException.class,()->submission.prepareHeld(context,generate));
        assertEquals("EXPIRED",submission.reservationHeld(context,command, ignored -> Optional.empty()).status());
        when(store.lock(job)).thenReturn(state("PREPARING"),state("CANCELLED"));
        assertEquals("CANCELLED",submission.cancelReservationHeld(context,job,command).status());
        verify(store).cancelReservation(any());verifyNoInteractions(delegations);
    }
    @Test void cancelledReservationCannotBeReservedOrPreparedAgain(){
        when(store.byCommand(command)).thenReturn(Optional.of(state("CANCELLED")));
        assertThrows(AccessDeniedException.class,()->submission.reserveHeld(context,generate,until));
        assertThrows(IllegalStateException.class,()->submission.prepareHeld(context,generate));verifyNoInteractions(delegations,rows,audit);
    }
    @Test void wrongOwnerCannotReadOrCancel(){
        setUnchecked(context,"actor",8L);
        assertThrows(IllegalStateException.class,()->submission.reservationHeld(context,command, ignored -> Optional.empty()));
        assertThrows(IllegalStateException.class,()->submission.cancelReservationHeld(context,job,command));verifyNoInteractions(delegations,audit);
    }
    @Test void directPreparationRecoveryRequiresOriginalPreviewAndRechecksBothParentPermissions() {
        when(store.reservation(any())).thenReturn(Optional.empty());
        assertThrows(AccessDeniedException.class, () -> submission.reservationHeld(context,command, ignored -> Optional.empty()));
        UUID preview = UUID.randomUUID();
        var recovered = submission.reservationHeld(context,command,p -> Optional.of(new com.tiny.platform.infrastructure.export.core.NativeDemoUsageConfirmation.Prepared(
            preview,command,"generate","a".repeat(64),"b".repeat(64),"16",until,p)));
        assertEquals("RESERVED",recovered.status());
        assertEquals(preview,recovered.preparation().previewId());
        assertEquals(until,recovered.expiresAt());
        verify(context).decide(eq("generate"),eq("generation/"+job),any());
        verify(context).decide(eq("create"),eq("generation/"+job+"/row/100"),any());
        verifyNoInteractions(delegations,rows,audit);
    }
    @Test void explicitExpiryCannotExceedCurrentOriginalAuthority(){
        assertDoesNotThrow(()->JdbcNativeDemoGenerationSubmission.validateReservationExpiry(now,until,until,until));
        assertThrows(AccessDeniedException.class,()->JdbcNativeDemoGenerationSubmission.validateReservationExpiry(now,until.plusSeconds(1),until,until.plusSeconds(60)));
        assertThrows(AccessDeniedException.class,()->JdbcNativeDemoGenerationSubmission.validateReservationExpiry(now,until.plusSeconds(1),until.plusSeconds(60),until));
        assertThrows(AccessDeniedException.class,()->JdbcNativeDemoGenerationSubmission.validateReservationExpiry(now,now,until,until));
        assertThrows(AccessDeniedException.class,()->JdbcNativeDemoGenerationSubmission.validateReservationExpiry(now,until.plusNanos(1),until.plusSeconds(1),until.plusSeconds(1)));
    }
    @Test void reservationAndCancellationUseRealMutationAuditWithoutPhysicalLease(){
        var repository=mock(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class);
        var registry=mock(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.class);
        when(registry.requireExecutionPoints(anySet())).thenReturn(new com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.Operation("test:demo:generate","native-demo-usage-dataset",Set.of("test.generate"),new com.tiny.platform.accesscontrol.domain.pbac.AttributeSchema(Map.of())));
        var actual=new NativeDemoUsageMutationAudit(repository,mapper,registry);
        for(String verb:List.of("GENERATE_RESERVED","GENERATE_RESERVATION_CANCELLED"))actual.accept(new JdbcNativeDemoUsageRows.Mutation(7,"PLATFORM",null,verb,command,List.of(),"ABSENT",plan.inputHash(),plan.inputHash(),"a".repeat(64),job,0,17));
        verify(repository,times(2)).saveAndFlush(any());
    }
    @Test void reservationAuditCannotClaimAnExecutionLease(){
        var repository=mock(com.tiny.platform.infrastructure.auth.audit.repository.AuthorizationAuditLogRepository.class);
        var actual=new NativeDemoUsageMutationAudit(repository,mapper,mock(com.tiny.platform.accesscontrol.domain.pbac.OperationRegistry.class));
        assertThrows(IllegalArgumentException.class,()->actual.accept(new JdbcNativeDemoUsageRows.Mutation(7,"PLATFORM",null,"GENERATE_RESERVED",command,List.of(),"ABSENT",plan.inputHash(),plan.inputHash(),"a".repeat(64),job,1,17)));
        verifyNoInteractions(repository);
    }
    @Test void deniedServiceCoveragePreventsEnqueueAndSubmissionAudit(){
        var proof=mock(DelegationAuthority.Delegation.class);var proofId=UUID.randomUUID();when(proof.id()).thenReturn(proofId);
        when(resolver.parent(any())).thenReturn(List.of());when(delegations.capture(anyList(),eq(command),anyString())).thenReturn(proof);
        when(resolver.plannedBatch(any(),eq(0L),eq(2))).thenReturn(List.of());
        doThrow(new AccessDeniedException("Second row service source denied")).when(delegations).verifySubmissionCoverage(eq(proofId),anyList(),anyList(),anyString());
        assertThrows(AccessDeniedException.class,()->submission.commitHeld(context,Map.of("verb","generate","jobId",job.toString(),"commandId",command.toString(),"inputHash",plan.inputHash(),"firstRowId","100","lastRowId","101")));
        verify(store,never()).enqueue(any(),any(),any());verifyNoInteractions(audit);
    }
    @Test void authorizedHundredThousandRowPlanEnqueuesOneJobWithVerifiableCoverage() {
        var large = new NativeDemoGenerationPlan(new NativeDemoUsageCommands.Generate(command,generate.firstDate(),
                7,2000,generate.productCode(),100_000),100,mapper);
        var ready = new JdbcNativeDemoGenerationStore.State(job,command,7,"PLATFORM",null,large.inputHash(),
                NativeDemoGenerationPlan.definitionHash(),large,0,"PREPARING",1,null,null,null,0,null);
        var proofId = UUID.randomUUID();
        var pending = new JdbcNativeDemoGenerationStore.State(job,command,7,"PLATFORM",null,large.inputHash(),
                NativeDemoGenerationPlan.definitionHash(),large,0,"PENDING",2,proofId,until,null,0,null);
        when(store.lock(job)).thenReturn(ready,pending);
        when(store.reservation(any())).thenReturn(Optional.empty());
        var evidence = new DelegationAuthority.Evidence("original-source","1",Instant.EPOCH,until,until);
        var proof = mock(DelegationAuthority.Delegation.class);
        when(proof.id()).thenReturn(proofId);
        when(proof.evidence()).thenReturn(evidence);
        when(delegations.capture(anyList(),eq(command),anyString())).thenReturn(proof);
        when(delegations.verifyFixedPlanRange(eq(proofId),anyList(),eq("demo-generator"))).thenReturn(true);
        var result = submission.commitHeld(context,Map.of("verb","generate","jobId",job.toString(),"commandId",command.toString(),
                "inputHash",large.inputHash(),"firstRowId","100","lastRowId","100099"));
        assertEquals(100_000,result.expectedRows());
        var ordered = inOrder(delegations,store,audit);
        ordered.verify(delegations).verifyFixedPlanRange(eq(proofId),anyList(),eq("demo-generator"));
        ordered.verify(store).enqueue(job,proofId,until);
        var captor = org.mockito.ArgumentCaptor.forClass(JdbcNativeDemoUsageRows.Mutation.class);
        ordered.verify(audit).accept(captor.capture());
        assertEquals(new JdbcNativeDemoUsageRows.SubmissionCoverage("FIXED_RANGE",proofId,100_000,100,100099),
                captor.getValue().submissionCoverage());
        verify(delegations,never()).verifySubmissionCoverage(any(),anyList(),anyList(),anyString());
    }
    @Test void directPreparationUsesCapacityAndOriginalDeadline() {
        when(store.byCommand(command)).thenReturn(Optional.empty());
        when(rows.allocate(context,2)).thenReturn(100L);
        when(store.lock(any())).thenReturn(state("PREPARING"));
        when(store.reservation(any())).thenReturn(Optional.empty());
        submission.prepareHeld(context,generate);
        var order = inOrder(store,rows);
        order.verify(store).reserveCapacity(7);
        order.verify(rows).allocate(context,2);
        order.verify(store).preparing(any(),eq(context),eq(generate),any(),eq(NativeDemoGenerationPlan.definitionHash()),eq(now.plusSeconds(300)));
    }
    @Test void coverageChecksAllRowsInBoundedBatchesBeforeEnqueue(){
        var largeCommand=new NativeDemoUsageCommands.Generate(command,generate.firstDate(),7,2000,generate.productCode(),100_000);
        var large=new NativeDemoGenerationPlan(largeCommand,100,mapper);
        var largeState=new JdbcNativeDemoGenerationStore.State(job,command,7,"PLATFORM",null,large.inputHash(),NativeDemoGenerationPlan.definitionHash(),large,0,"PREPARING",1,null,null,null,0,null);
        when(store.lock(job)).thenReturn(largeState);when(resolver.parent(any())).thenReturn(List.of());
        var proof=mock(DelegationAuthority.Delegation.class);when(proof.id()).thenReturn(UUID.randomUUID());
        var evidence=new DelegationAuthority.Evidence("original-source","1",Instant.EPOCH,until,until);when(proof.evidence()).thenReturn(evidence);
        when(delegations.capture(anyList(),eq(command),anyString())).thenReturn(proof);when(resolver.plannedBatch(any(),anyLong(),anyInt())).thenReturn(List.of());
        // Receipt construction is irrelevant; inspect the complete checks before the enqueue write.
        doThrow(new IllegalStateException("observed enqueue")).when(store).enqueue(any(),any(),any());
        assertThrows(IllegalStateException.class,()->submission.commitHeld(context,Map.of("verb","generate","jobId",job.toString(),"commandId",command.toString(),"inputHash",large.inputHash(),"firstRowId","100","lastRowId","100099")));
        for(long offset=0;offset<99840;offset+=256)verify(resolver).plannedBatch(largeState,offset,256);
        verify(resolver).plannedBatch(largeState,99840,160);verify(delegations,times(391)).verifySubmissionCoverage(any(),anyList(),anyList(),anyString());
    }
    @Test void reservationRechecksAllRowsAndFlushesDecisionsBeforeTheBufferLimit() {
        var input = new NativeDemoUsageCommands.Generate(command, generate.firstDate(), 1, 513, generate.productCode());
        var large = new NativeDemoGenerationPlan(input, 100, mapper);
        var largeState = new JdbcNativeDemoGenerationStore.State(job, command, 7, "PLATFORM", null,
            large.inputHash(), NativeDemoGenerationPlan.definitionHash(), large, 0, "PREPARING", 1, null, null, null, 0, null);
        when(store.byCommand(command)).thenReturn(Optional.of(largeState));
        assertEquals(513L, submission.reservationHeld(context, command, ignored -> Optional.empty()).plan().expectedRows());
        verify(context, times(513)).decide(eq("create"), anyString(), any());
        var order = inOrder(context);
        order.verify(context).decide(eq("create"), eq("generation/" + job + "/row/355"), any());
        order.verify(context).flushDecisions();
        order.verify(context).decide(eq("create"), eq("generation/" + job + "/row/611"), any());
        order.verify(context).flushDecisions();
        order.verify(context).decide(eq("create"), eq("generation/" + job + "/row/612"), any());
        verifyNoInteractions(delegations);
    }
    private JdbcNativeDemoGenerationStore.State state(String status){return new JdbcNativeDemoGenerationStore.State(job,command,7,"PLATFORM",null,plan.inputHash(),NativeDemoGenerationPlan.definitionHash(),plan,0,status,1,null,null,null,0,null);}
    private static void set(Object target,String name,Object value)throws Exception{var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);}
    private static void setUnchecked(Object target,String name,Object value){try{set(target,name,value);}catch(Exception e){throw new IllegalStateException(e);}}
}
