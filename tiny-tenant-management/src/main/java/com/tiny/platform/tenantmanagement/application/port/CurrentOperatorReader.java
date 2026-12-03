package com.tiny.platform.tenantmanagement.application.port;

/** Reads the minimum authenticated operator snapshot needed by tenant audit detail. */
public interface CurrentOperatorReader {

    OperatorSnapshot currentOperator();

    record OperatorSnapshot(Long userId, String username) {}
}
