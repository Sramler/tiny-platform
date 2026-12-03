package com.tiny.platform.infrastructure.scheduling.service;

/** Business transport facade. Never derive tenant or attempt from untrusted task parameters. */
public interface JobResultCallback {
    boolean callback(Long instanceId, int attempt, Long tenantId, String token, JobHandler.Observation observation);
}
