package com.tiny.platform.infrastructure.export.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Decision;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome;
import com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext;
import com.tiny.platform.infrastructure.export.core.NativeExportCommands;
import com.tiny.platform.infrastructure.export.core.NativeExportCapacityExceeded;
import com.tiny.platform.infrastructure.export.core.NativeExportCommands.Mode;
import com.tiny.platform.infrastructure.export.core.NativeExportConfirmation.*;
import com.tiny.platform.infrastructure.export.core.NativeExportRequest;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class JdbcNativeExportAutoDeliveryTest {
    private final NativeExportRequestAuthority authority = mock();
    private final JdbcNativeExportPreparations store = mock();
    private final NativeExportCapture capture = mock();
    private final NativeExportDocuments documents = new NativeExportDocuments(new tools.jackson.databind.ObjectMapper());
    private final NativeExportRequestAuthority.Context base = mock(), full = mock();
    private final UUID command = UUID.randomUUID(), preview = UUID.randomUUID(), job = UUID.randomUUID();
    private final String hash = "a".repeat(64);
    private final NativeExportRequest request = new NativeExportRequest("report", 128, List.of(new NativeExportRequest.Sheet(
            "users", "user", Map.of(), List.of(new NativeExportRequest.Column("用户名","username",List.of(),Map.of())),null,Map.of())));
    private final Intent intent = new Intent(command,Mode.ASYNC,request,new Expected("1","PLATFORM",null));
    private final JdbcNativeExportConfirmation confirmation = new JdbcNativeExportConfirmation(authority,store,capture,documents);

    @BeforeEach void bindAuthorizedScope() {
        var principal = mock(VerifiedCredentialContext.Snapshot.class);
        when(principal.subjectId()).thenReturn(1L);
        when(principal.scopeType()).thenReturn("PLATFORM");
        when(principal.scopeId()).thenReturn(null);
        when(base.original()).thenReturn(principal);
        when(full.original()).thenReturn(principal);
        when(capture.maximumRows()).thenReturn(1_000_000L);
        selected(0,0);
        when(authority.execute(any(),eq(request),any())).thenAnswer(call -> {
            var work = call.<Function<NativeExportRequestAuthority.Context,Object>>getArgument(2);
            return work.apply(call.getArgument(0)==Mode.ASYNC ? base : full);
        });
        when(authority.withDownloadSources(eq(base),eq(request),any())).thenAnswer(call ->
                call.<Function<NativeExportRequestAuthority.Context,Object>>getArgument(2).apply(full));
        when(store.create(any(),any(),any(),eq(true))).thenAnswer(call -> {
            Intent resolved = call.getArgument(1);
            return new Prepared(preview,command,resolved.mode(),hash,hash,"1",Instant.MAX);
        });
    }

    @ParameterizedTest
    @CsvSource({"1000,true,SYNC","1001,true,SYNC","100000,true,SYNC","100001,true,ASYNC","1000000,true,ASYNC","10000,false,ASYNC","1,false,ASYNC"})
    void routesFromAuthorizedSelectionAndDownloadSource(long count, boolean download, Mode expected) {
        selected(count, count);
        when(authority.hasDownloadSource(base)).thenReturn(download);
        assertEquals(expected,confirmation.prepareAuto(intent).mode());
        verify(authority).authorize(eq(base),any(),eq(Mode.ASYNC),eq(request));
        verify(authority, times(expected==Mode.SYNC ? 1 : 0)).authorizeImmediateDownload(eq(full),any(),eq(request));
    }

    @Test void onlyAnIndependentDownloadPolicyDenialCanFallBackToTaskDelivery() {
        when(authority.hasDownloadSource(base)).thenReturn(true);
        doThrow(rejected("EXPLICIT_DENY")).when(authority).authorizeImmediateDownload(eq(full),any(),eq(request));
        assertEquals(Mode.ASYNC,confirmation.prepareAuto(intent).mode());
        verify(authority,times(2)).authorize(eq(base),any(),eq(Mode.ASYNC),eq(request));
        verify(store,times(1)).create(eq(base),any(),any(),eq(true));
    }

    @Test void staleAuthorizationIsPropagatedWithoutPreparingAnotherMode() {
        when(authority.hasDownloadSource(base)).thenReturn(true);
        doThrow(rejected("AUTHORIZATION_SNAPSHOT_STALE")).when(authority).authorizeImmediateDownload(eq(full),any(),eq(request));
        assertThrows(AuthorizationRejected.class, () -> confirmation.prepareAuto(intent));
        verify(store,never()).create(any(),any(),any(),anyBoolean());
    }

    @Test void capacityOrDataDenialCannotCreateAPreview() {
        selected(1_000_001L, 1_000_001L);
        assertThrows(IllegalArgumentException.class, () -> confirmation.prepareAuto(intent));
        doThrow(new AccessDeniedException("field")).when(authority).authorize(eq(base),any(),eq(Mode.ASYNC),eq(request));
        assertThrows(AccessDeniedException.class, () -> confirmation.prepareAuto(intent));
        verify(store,never()).create(any(),any(),any(),anyBoolean());
    }

    @Test
    void pendingAutomaticSyncPreviewRejectsGrowthBeforeSubmittingAnyJob() {
        var held = held(Mode.SYNC,true,false);
        var confirm = new Commit(preview,command);
        when(store.hint(confirm)).thenReturn(held);
        when(store.load(full,confirm)).thenReturn(held);
        selected(100_001, 100_001);
        var error = assertThrows(ResponseStatusException.class, () -> confirmation.commit(Mode.SYNC,confirm));
        assertEquals(409,error.getStatusCode().value());
        verify(capture,never()).submitPrepared(any(),any());
    }

    @Test void autoCannotReuseAnExplicitPreviewWithTheSameCommand() {
        var held = held(Mode.ASYNC,false,false);
        when(store.existingMode(base,command)).thenReturn(Optional.of(Mode.ASYNC));
        when(store.existing(base,command)).thenReturn(Optional.of(held));
        assertThrows(AccessDeniedException.class, () -> confirmation.prepareAuto(intent));
        verify(store,never()).create(any(),any(),any(),anyBoolean());
    }

    @Test void consumedAutomaticSyncCommitReplaysItsOriginalJobAfterGrowth() {
        var previous = new NativeExportCommands.Submitted(job,"PLATFORM",null,1L,"QUEUED",Instant.parse("2026-12-04T00:00:00Z"));
        var held = new JdbcNativeExportPreparations.Held(preview,command,job,Mode.SYNC,request,hash,true,true,
                documents.mapper().writeValueAsString(previous),Instant.MAX);
        var confirm = new Commit(preview,command);
        when(store.hint(confirm)).thenReturn(held);
        when(store.load(full,confirm)).thenReturn(held);
        when(capture.submitPrepared(new NativeExportCommands.Submit(command,request,Mode.SYNC),job)).thenReturn(previous);
        assertEquals(previous,confirmation.commit(Mode.SYNC,confirm));
        verify(authority).authorize(full,job,Mode.SYNC,request);
        verify(authority,never()).countBudget(any(),any(),any());
        verify(store,never()).consume(any(),any(),any());
    }

    @Test void explicitSyncRejectsMoreThanAHundredThousandRows() {
        selected(100_001, 100_001);
        var sync = new Intent(command, Mode.SYNC, request, intent.expected());
        assertThrows(NativeExportCapacityExceeded.class, () -> confirmation.prepare(sync));
        verify(store, never()).create(any(), any(), any(), anyBoolean());
    }

    @Test void autoSelectionRespectsLowerDeploymentLimit() {
        when(capture.maximumRows()).thenReturn(40_000L);
        selected(40_001L, 40_001L);
        assertThrows(NativeExportCapacityExceeded.class, () -> confirmation.prepareAuto(intent));
    }

    @ParameterizedTest
    @CsvSource({"100,SYNC", "101,ASYNC"})
    void routesAtConfiguredSyncThreshold(long rows, Mode expected) {
        var lowerThreshold = new JdbcNativeExportConfirmation(authority, store, capture, documents, 100);
        selected(rows, rows);
        when(authority.hasDownloadSource(base)).thenReturn(true);
        assertEquals(expected, lowerThreshold.prepareAuto(intent).mode());
    }

    @Test void lackOfDownloadPermissionCanStillQueueTheApprovedSelection() {
        selected(100_000, 250_001);
        when(authority.hasDownloadSource(base)).thenReturn(false);
        assertEquals(Mode.ASYNC, confirmation.prepareAuto(intent).mode());
    }

    @Test void cellCountMayRouteAnOtherwiseSmallSelectionToBackground() {
        selected(100_000, 2_500_000);
        when(authority.hasDownloadSource(base)).thenReturn(true);
        assertEquals(Mode.SYNC, confirmation.prepareAuto(intent).mode());
        selected(100_000, 2_500_001);
        assertEquals(Mode.ASYNC, confirmation.prepareAuto(intent).mode());
        selected(1_000_000, 25_000_000);
        assertEquals(Mode.ASYNC, confirmation.prepareAuto(intent).mode());
        selected(1_000_000, 25_000_001);
        assertThrows(NativeExportCapacityExceeded.class, () -> confirmation.prepareAuto(intent));
    }

    private void selected(long rows, long cells) {
        doAnswer(call -> {
            NativeExportCapacity limit = call.getArgument(2);
            limit.require(rows, cells);
            return new NativeExportCapacity.Selection(rows, cells);
        }).when(authority).countBudget(any(), eq(request), any());
    }

    private JdbcNativeExportPreparations.Held held(Mode mode,boolean automatic,boolean consumed) {
        return new JdbcNativeExportPreparations.Held(preview,command,job,mode,request,hash,automatic,consumed,null,Instant.MAX);
    }

    private static AuthorizationRejected rejected(String reason) {
        return new AuthorizationRejected(new Decision(Outcome.DENY,reason,Set.of(),Set.of(),Set.of()));
    }
}
