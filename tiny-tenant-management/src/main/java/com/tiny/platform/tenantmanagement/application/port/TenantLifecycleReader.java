package com.tiny.platform.tenantmanagement.application.port;

import java.util.Optional;

/** Outbound port for lifecycle-sensitive tenant use cases. */
public interface TenantLifecycleReader {

    Optional<TenantLifecycleSnapshot> findById(Long tenantId);

    record TenantLifecycleSnapshot(Long id, String code, String name, String lifecycleStatus) {
    }
}
