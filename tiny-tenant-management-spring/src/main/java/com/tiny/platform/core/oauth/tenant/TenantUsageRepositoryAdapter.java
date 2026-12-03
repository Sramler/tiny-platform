package com.tiny.platform.core.oauth.tenant;

import com.tiny.platform.infrastructure.auth.user.repository.TenantUserRepository;
import com.tiny.platform.tenantmanagement.infrastructure.spring.service.TenantRetainedStorageUsage;

import com.tiny.platform.tenantmanagement.application.port.TenantUsageReader;
import org.springframework.stereotype.Component;

/**
 * Native context usage adapter that composes usage owned by Identity and Export.
 */
@Component
public class TenantUsageRepositoryAdapter implements TenantUsageReader {

    private static final String ACTIVE = "ACTIVE";

    private final TenantUserRepository tenantUserRepository;
    private final TenantRetainedStorageUsage retainedStorage;

    public TenantUsageRepositoryAdapter(TenantUserRepository tenantUserRepository,
                                        TenantRetainedStorageUsage retainedStorage) {
        this.tenantUserRepository = tenantUserRepository;
        this.retainedStorage = java.util.Objects.requireNonNull(retainedStorage);
    }

    @Override
    public long countActiveUsers(Long tenantId) {
        return tenantUserRepository.countByTenantIdAndStatus(tenantId, ACTIVE);
    }

    @Override
    public long sumRetainedContextStorageBytes(Long tenantId) {
        if(tenantId==null || tenantId<=0)throw new IllegalArgumentException("Positive exact tenant required");
        return retainedStorage.retainedBytes(tenantId);
    }

    private long nullToZero(Long value) {
        return value == null ? 0L : value;
    }
}
