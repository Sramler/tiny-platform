package com.tiny.platform.accesscontrol.spring.pbac;

import com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService;
import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Spring's object authorization adapter; it delegates to the existing final policy executor. */
public final class TinyObjectAuthorizationManager implements AuthorizationManager<PbacExecutionService.Invocation> {
    /** Retain the policy reason through Spring's standard AuthorizationDeniedException result. */
    public record Rejected(PolicyModel.Decision decision) implements AuthorizationResult {
        public Rejected {
            Objects.requireNonNull(decision);
            if (decision.outcome() == PolicyModel.Outcome.ALLOW) throw new IllegalArgumentException("Rejected decision required");
        }
        @Override public boolean isGranted() { return false; }
    }
    private final PbacExecutionService execution;

    public TinyObjectAuthorizationManager(PbacExecutionService execution) {
        this.execution = Objects.requireNonNull(execution);
    }

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication,
                                         PbacExecutionService.Invocation object) {
        var supplied = authentication.get();
        if (supplied == null || !supplied.isAuthenticated() || supplied instanceof AnonymousAuthenticationToken
                || supplied != SecurityContextHolder.getContext().getAuthentication()) {
            return new AuthorizationDecision(false);
        }
        try {
            return execution.execute(object, () -> new AuthorizationDecision(true));
        } catch (PbacExecutionService.AuthorizationRejected denied) {
            return new Rejected(denied.decision());
        }
    }

    /** The final object's deadline remains binding until its owning transaction commits. */
    public static Consumer<Instant> commitFence(Clock clock) {
        return commitFence(clock, () -> new AccessDeniedException("Object authorization expired before commit"));
    }

    public static Consumer<Instant> commitFence(Clock clock, Supplier<AccessDeniedException> expired) {
        Objects.requireNonNull(clock);
        Objects.requireNonNull(expired);
        return deadline -> {
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                throw new IllegalStateException("Object authorization requires its owning transaction");
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void beforeCommit(boolean readOnly) {
                    if (!clock.instant().isBefore(deadline)) {
                        throw expired.get();
                    }
                }
            });
        };
    }

}
