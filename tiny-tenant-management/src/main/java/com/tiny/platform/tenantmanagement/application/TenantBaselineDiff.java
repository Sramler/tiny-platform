package com.tiny.platform.tenantmanagement.application;
import com.tiny.platform.tenantmanagement.application.model.PlatformTemplateDiffResult;
/** Compares only explicit immutable native provenance; never infers ownership by names, permissions or paths. */
public interface TenantBaselineDiff {PlatformTemplateDiffResult diff(long tenantId);}
