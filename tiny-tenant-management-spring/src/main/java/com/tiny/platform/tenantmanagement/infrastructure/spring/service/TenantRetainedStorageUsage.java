package com.tiny.platform.tenantmanagement.infrastructure.spring.service;

import com.tiny.platform.tenantmanagement.application.port.TenantStorageUsageContributor;
import java.util.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Required context contributions are composed without host repositories or legacy projections. */
@org.springframework.stereotype.Component
public final class TenantRetainedStorageUsage {
    private final List<TenantStorageUsageContributor> contributors;
    public TenantRetainedStorageUsage(List<TenantStorageUsageContributor> supplied) {
        var ids=new HashSet<String>();var copy=new ArrayList<TenantStorageUsageContributor>();
        for(var contributor:Objects.requireNonNull(supplied)) {
            Objects.requireNonNull(contributor);
            String id=contributor.contributionId();
            if(id==null || !id.matches("[a-z][a-z0-9-]{1,63}") || !ids.add(id))
                throw new IllegalArgumentException("Unique registered storage contribution required");
            copy.add(contributor);
        }
        if(!ids.contains(TenantStorageUsageContributor.EXPORT_ARTIFACT)||!ids.contains("scoped-avatar"))
            throw new IllegalStateException("Native retained export storage contribution is required");
        copy.sort(Comparator.comparing(TenantStorageUsageContributor::contributionId));
        contributors=List.copyOf(copy);
    }
    public long retainedBytes(long tenantId) {
        if(tenantId<=0)throw new IllegalArgumentException("Positive exact tenant required");
        if(!TransactionSynchronizationManager.isActualTransactionActive()
            || !Objects.equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel(),TransactionDefinition.ISOLATION_REPEATABLE_READ))
            throw new IllegalStateException("Owned repeatable-read tenant quota transaction required");
        long total=0;
        for(var contributor:contributors) {
            long value=contributor.retainedBytes(tenantId);
            if(value<0)throw new IllegalStateException("Invalid retained storage contribution");
            total=Math.addExact(total,value);
        }
        return total;
    }
}
