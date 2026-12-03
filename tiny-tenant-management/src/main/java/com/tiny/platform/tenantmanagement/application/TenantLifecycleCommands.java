package com.tiny.platform.tenantmanagement.application;
/** Owns final lifecycle authorization and atomic tenant state transition. */
public interface TenantLifecycleCommands {
    void deleteBatch(java.util.List<Long> tenantIds);
    void execute(Long tenantId,String command);
}
