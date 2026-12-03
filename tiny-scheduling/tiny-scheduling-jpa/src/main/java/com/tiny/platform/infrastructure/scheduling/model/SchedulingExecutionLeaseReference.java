package com.tiny.platform.infrastructure.scheduling.model;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
/** Invocation-local capability copied from the persistent lease; never reconstructed from lockedBy. */
public record SchedulingExecutionLeaseReference(long instanceId,UUID delegationId,String principal,String worker,long epoch,Instant until,String inputHash) implements Serializable {}
