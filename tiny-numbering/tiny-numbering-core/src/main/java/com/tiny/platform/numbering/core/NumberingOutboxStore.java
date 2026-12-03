package com.tiny.platform.numbering.core;

import java.time.Instant;
import java.util.List;

public interface NumberingOutboxStore {
    List<NumberingOutboxEvent> claim(String owner, Instant now, Instant leaseUntil, int limit);
    void markPublished(String id, String owner, Instant now);
    void markFailed(String id, String owner, Instant retryAt, String error, int maxAttempts);
}
