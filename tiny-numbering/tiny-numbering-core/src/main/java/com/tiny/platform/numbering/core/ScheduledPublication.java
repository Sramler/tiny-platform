package com.tiny.platform.numbering.core;

/** Claim token fences competing executors; payload identity is reloaded by the authorization adapter. */
public record ScheduledPublication(long scheduleId,String tenantId,String ruleCode,int version,long expectedLockVersion,String leaseToken) {}
