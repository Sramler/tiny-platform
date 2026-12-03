package com.tiny.platform.tenantmanagement.infrastructure.spring.service;

import com.tiny.platform.infrastructure.core.exception.code.ErrorCode;
import com.tiny.platform.infrastructure.core.exception.exception.BusinessException;
import com.tiny.platform.infrastructure.core.exception.exception.NotFoundException;
import com.tiny.platform.tenantmanagement.application.port.TenantUsageReader;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.entity.Tenant;
import com.tiny.platform.tenantmanagement.infrastructure.jpa.repository.TenantRepository;
import org.springframework.stereotype.Service;

@Service
public class TenantQuotaService implements com.tiny.platform.tenantmanagement.application.TenantQuotaPolicy {

    private static final long BYTES_PER_GB = 1024L * 1024L * 1024L;

    private final TenantRepository tenantRepository;
    private final TenantUsageReader tenantUsageReader;

    public TenantQuotaService(TenantRepository tenantRepository,
                              TenantUsageReader tenantUsageReader) {
        this.tenantRepository = tenantRepository;
        this.tenantUsageReader = tenantUsageReader;
    }

    public void validateQuotaSettingsForCreate(Integer maxUsers, Integer maxStorageGb) {
        if (maxUsers != null && maxUsers < 1) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "新建租户的最大用户数不能小于 1");
        }
        if (maxStorageGb != null && maxStorageGb < 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "存储配额不能为负数");
        }
    }

    public void validateQuotaSettingsForUpdate(Integer maxUsers, Integer maxStorageGb) {
        if (maxUsers != null && maxUsers < 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "最大用户数不能为负数");
        }
        if (maxStorageGb != null && maxStorageGb < 0) {
            throw new BusinessException(ErrorCode.INVALID_PARAMETER, "存储配额不能为负数");
        }
    }

    public void assertCanCreateUsers(Long tenantId, int increment, String operation) {
        if (increment <= 0) {
            return;
        }
        Tenant tenant = requireTenant(tenantId);
        Integer maxUsers = tenant.getMaxUsers();
        if (maxUsers != null && maxUsers < 0) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_INVALID, "当前租户缺少有效用户配额");
        }
        long activeUsers = tenantUsageReader.countActiveUsers(tenantId);
        if (!com.tiny.platform.tenantmanagement.application.TenantUserQuota.allows(maxUsers == null ? null : maxUsers.longValue(), activeUsers, increment)) {
            throw new BusinessException(
                ErrorCode.RESOURCE_STATE_INVALID,
                "当前租户用户配额不足，无法执行 " + operation + "；已用 " + activeUsers + " / 上限 " + maxUsers
            );
        }
    }

    public void assertMaxUsersNotBelowCurrentUsage(Long tenantId, Integer newMaxUsers) {
        if (newMaxUsers == null) {
            return;
        }
        long activeUsers = tenantUsageReader.countActiveUsers(tenantId);
        if (newMaxUsers < activeUsers) {
            throw new BusinessException(
                ErrorCode.RESOURCE_STATE_INVALID,
                "最大用户数不能低于当前已用数量 " + activeUsers
            );
        }
    }

    @org.springframework.transaction.annotation.Transactional(isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void assertStorageQuotaAvailable(Long tenantId, long additionalBytes, String operation) {
        if (tenantId == null || additionalBytes <= 0) {
            return;
        }
        Tenant tenant = requireTenant(tenantId);
        Integer maxStorageGb = tenant.getMaxStorageGb();
        if (maxStorageGb == null || maxStorageGb < 0) {
            throw new BusinessException(ErrorCode.RESOURCE_STATE_INVALID, "当前租户缺少有效存储配额");
        }
        long usedBytes = resolveUsedStorageBytes(tenantId);
        long limitBytes = maxStorageGb.longValue() * BYTES_PER_GB;
        if (usedBytes < 0 || usedBytes > limitBytes || additionalBytes > limitBytes - usedBytes) {
            throw new BusinessException(
                ErrorCode.RESOURCE_STATE_INVALID,
                "当前租户存储配额不足，无法执行 " + operation + "；已用 "
                    + usedBytes + " B / 上限 " + limitBytes + " B"
            );
        }
    }

    @org.springframework.transaction.annotation.Transactional(isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public void assertMaxStorageNotBelowCurrentUsage(Long tenantId, Integer newMaxStorageGb) {
        if (newMaxStorageGb == null) {
            return;
        }
        long usedBytes = resolveUsedStorageBytes(tenantId);
        long limitBytes = newMaxStorageGb.longValue() * BYTES_PER_GB;
        if (limitBytes < usedBytes) {
            throw new BusinessException(
                ErrorCode.RESOURCE_STATE_INVALID,
                "存储配额不能低于当前已用空间 " + usedBytes + " B"
            );
        }
    }

    @org.springframework.transaction.annotation.Transactional(isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public long resolveUsedStorageBytes(Long tenantId) {
        if (tenantId == null) {
            return 0L;
        }
        return tenantUsageReader.sumRetainedContextStorageBytes(tenantId);
    }

    private Tenant requireTenant(Long tenantId) {
        if (tenantId == null) {
            throw new BusinessException(ErrorCode.MISSING_PARAMETER, "缺少租户信息");
        }
        return tenantRepository.findById(tenantId)
            .orElseThrow(() -> new NotFoundException("租户", tenantId));
    }

}
