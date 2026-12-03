package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.*;
import java.util.Set;
import org.junit.jupiter.api.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TinyObjectAuthorizationManagerTest {
    private final PbacExecutionService execution = mock(PbacExecutionService.class);
    private final TinyObjectAuthorizationManager manager = new TinyObjectAuthorizationManager(execution);
    private final PbacExecutionService.Invocation invocation = new PbacExecutionService.Invocation("point", "7");
    @AfterEach void clear() { SecurityContextHolder.clearContext(); if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization(); }
    @Test void anonymousAndDifferentPrincipalCannotReachFinalExecution() {
        assertFalse(manager.authorize(() -> null, invocation).isGranted());
        var auth = UsernamePasswordAuthenticationToken.authenticated("user", "", java.util.List.of());
        assertFalse(manager.authorize(() -> auth, invocation).isGranted());
        verifyNoInteractions(execution);
    }
    @Test void authenticatedRequestStillNeedsAnObjectAllow() {
        var auth = UsernamePasswordAuthenticationToken.authenticated("user", "", java.util.List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
        doThrow(new PbacExecutionService.AuthorizationRejected(new PolicyModel.Decision(PolicyModel.Outcome.DENY,
            "NO_COMPLETE_AUTHORIZATION", Set.of(), Set.of(), Set.of()))).when(execution).execute(eq(invocation), any());
        assertFalse(manager.authorize(() -> auth, invocation).isGranted());
        var denied=assertThrows(AuthorizationDeniedException.class, () -> manager.verify(() -> auth, invocation));
        var result=assertInstanceOf(TinyObjectAuthorizationManager.Rejected.class,denied.getAuthorizationResult());
        assertEquals("NO_COMPLETE_AUTHORIZATION",result.decision().reason());
    }
    @Test void infrastructureAndVerificationErrorsAreNotConvertedIntoSuccess() {
        var auth = UsernamePasswordAuthenticationToken.authenticated("user", "", java.util.List.of());
        SecurityContextHolder.getContext().setAuthentication(auth);
        doThrow(new IllegalStateException("configuration unavailable")).when(execution).execute(eq(invocation), any());
        assertThrows(IllegalStateException.class, () -> manager.authorize(() -> auth, invocation));
        var required=new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required(
            new com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Requirement("test:object:update","1",true,
                Set.of(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Method.PASSWORD),60));
        doThrow(required).when(execution).execute(eq(invocation),any());
        assertSame(required,assertThrows(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required.class,
            ()->manager.verify(()->auth,invocation)));
    }
    @Test void deadlineMustRemainValidThroughCommitAndRequiresTransaction() {
        var now = Instant.parse("2026-11-01T00:00:00Z");
        var fence = TinyObjectAuthorizationManager.commitFence(Clock.fixed(now, ZoneOffset.UTC));
        assertThrows(IllegalStateException.class, () -> fence.accept(now.plusSeconds(1)));
        TransactionSynchronizationManager.initSynchronization();
        fence.accept(now.plusSeconds(1));
        assertDoesNotThrow(() -> TransactionSynchronizationManager.getSynchronizations().getFirst().beforeCommit(false));
        fence.accept(now);
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
            () -> TransactionSynchronizationManager.getSynchronizations().getLast().beforeCommit(false));
        var stale = new AuthorizationDeniedException("expired");
        TinyObjectAuthorizationManager.commitFence(Clock.fixed(now, ZoneOffset.UTC), () -> stale).accept(now);
        assertSame(stale, assertThrows(AuthorizationDeniedException.class,
            () -> TransactionSynchronizationManager.getSynchronizations().getLast().beforeCommit(false)));
    }
}
