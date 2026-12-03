package com.tiny.platform.tenantmanagement.infrastructure.jpa.repository;

import com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant;
import com.tiny.platform.tenantmanagement.application.TenantLoginLifecycleReader;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface TenantRepository extends JpaRepository<Tenant, Long>, JpaSpecificationExecutor<Tenant>, TenantLoginLifecycleReader {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select t from Tenant t where t.id = :id")
    Optional<Tenant> findLockedById(@org.springframework.data.repository.query.Param("id") Long id);

    Optional<Tenant> findByCode(String code);
    Optional<Tenant> findByDomain(String domain);

    default boolean existsByCode(String code) {
        return findByCode(code).isPresent();
    }

    default boolean existsByDomain(String domain) {
        return findByDomain(domain).isPresent();
    }

    default Optional<String> findLoginBlockedLifecycleStatus(Long tenantId) {
        if (tenantId == null) {
            return Optional.empty();
        }
        return findById(tenantId)
            .map(Tenant::getLifecycleStatus)
            .filter(status -> "FROZEN".equalsIgnoreCase(status)
                || "DECOMMISSIONED".equalsIgnoreCase(status));
    }

    default boolean isTenantFrozen(Long tenantId) {
        return findLoginBlockedLifecycleStatus(tenantId)
            .filter(status -> "FROZEN".equalsIgnoreCase(status))
            .isPresent();
    }

    default boolean isTenantDecommissioned(Long tenantId) {
        return findLoginBlockedLifecycleStatus(tenantId)
            .filter(status -> "DECOMMISSIONED".equalsIgnoreCase(status))
            .isPresent();
    }
}
