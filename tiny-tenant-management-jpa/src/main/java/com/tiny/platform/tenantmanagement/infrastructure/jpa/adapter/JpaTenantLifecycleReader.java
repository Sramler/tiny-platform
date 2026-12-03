package com.tiny.platform.tenantmanagement.infrastructure.jpa.adapter;

import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import com.tiny.platform.tenantmanagement.application.port.TenantLifecycleReader;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** JPA adapter for the tenant-management lifecycle read port. */
@Repository
public class JpaTenantLifecycleReader implements TenantLifecycleReader {

    private final TenantRepository tenantRepository;

    public JpaTenantLifecycleReader(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Override
    public Optional<TenantLifecycleSnapshot> findById(Long tenantId) {
        return tenantRepository.findById(tenantId)
            .map(tenant -> new TenantLifecycleSnapshot(
                tenant.getId(),
                tenant.getCode(),
                tenant.getName(),
                tenant.getLifecycleStatus()
            ));
    }
}
