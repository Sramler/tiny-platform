package com.tiny.platform.infrastructure.scheduling.delegation;

import com.tiny.platform.identityaccess.application.port.DelegationAuthority;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Final authorization and lease fence execute in the same transaction as the protected mutation. */
public final class SchedulingDelegatedExecution {
    private final DelegationAuthority authority;
    private final SchedulingExecutionLeaseStore leases;
    public SchedulingDelegatedExecution(DelegationAuthority authority, SchedulingExecutionLeaseStore leases) {
        this.authority=java.util.Objects.requireNonNull(authority);
        this.leases=java.util.Objects.requireNonNull(leases);
    }
    private static void transaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Scheduling delegation requires the protected business transaction");
    }
    public DelegationAuthority.Delegation submit(List<DelegationAuthority.Binding> current, UUID command) {
        transaction(); return authority.capture(current,command,"scheduling-worker");
    }
    public SchedulingExecutionLease claim(long instance, UUID delegation, List<DelegationAuthority.Binding> current,
            String registeredPrincipal, String routingWorker, String inputHash, Duration lifetime) {
        transaction();
        revalidate(delegation,current,registeredPrincipal,DelegationAuthority.Stage.CLAIM);
        return leases.claim(instance,delegation,registeredPrincipal,routingWorker,inputHash,lifetime);
    }
    public void authorize(UUID delegation,List<DelegationAuthority.Binding> current,String principal,DelegationAuthority.Stage stage){
        transaction();revalidate(delegation,current,principal,stage);
    }
    public void require(SchedulingExecutionLease lease, List<DelegationAuthority.Binding> current, DelegationAuthority.Stage stage) {
        transaction(); leases.requireCurrent(lease);
        revalidate(lease.delegationId(),current,lease.workloadPrincipal(),stage);
    }
    private void revalidate(UUID delegation,List<DelegationAuthority.Binding> current,String principal,DelegationAuthority.Stage stage) {
        try { authority.revalidate(delegation,current,principal,stage); }
        catch(SchedulingAuthorizationFailure failure) { throw failure; }
        catch(com.tiny.platform.accesscontrol.application.pbac.PbacExecutionService.AuthorizationRejected failure) {
            if(failure.decision().outcome()==com.tiny.platform.accesscontrol.domain.pbac.PolicyModel.Outcome.ALLOW) throw failure;
            throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_POLICY_REJECTED,failure);
        }
        catch(com.tiny.platform.accesscontrol.application.pbac.OperationVerification.Required failure) {
            throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_VERIFICATION_REQUIRED,failure);
        }
        catch(org.springframework.security.access.AccessDeniedException | SecurityException
                | com.tiny.platform.identityaccess.application.port.VerifiedCredentialContext.Rejected failure) {
            if(SchedulingAuthorizationFailure.infrastructureFailure(failure)) throw failure;
            throw new SchedulingAuthorizationFailure(SchedulingAuthorizationFailure.Reason.ORIGINAL_AUTHORIZATION_REJECTED,failure);
        }
        // Missing/mismatched originals and original expiry retain their store-owned typed evidence.
        // Lease conflicts and unknown IllegalStateExceptions are deliberately outside this classification.
    }
    public SchedulingExecutionLease checkpoint(SchedulingExecutionLease lease, List<DelegationAuthority.Binding> current, Duration lifetime) {
        require(lease,current,DelegationAuthority.Stage.CHECKPOINT); return leases.renew(lease,lifetime);
    }
    public void relinquish(SchedulingExecutionLease lease, List<DelegationAuthority.Binding> current) {
        require(lease,current,DelegationAuthority.Stage.CHECKPOINT); leases.release(lease);
    }
    public void complete(SchedulingExecutionLease lease, List<DelegationAuthority.Binding> current, Runnable mutation) {
        require(lease,current,DelegationAuthority.Stage.FINAL_COMMIT);
        mutation.run();
        // Mutation callbacks may reach external systems; recheck before publishing the persistent result.
        require(lease,current,DelegationAuthority.Stage.FINAL_COMMIT);
        leases.release(lease);
    }
}
