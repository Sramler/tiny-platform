package com.tiny.platform.numbering.core;

/** Host must provide final authorization and atomic publication, not an unauthenticated store callback. */
@FunctionalInterface
public interface ScheduledRulePublicationExecutor {void execute(ScheduledPublication task);}
