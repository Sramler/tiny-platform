package com.tiny.platform.numbering.core;

import java.time.Clock;
import java.time.Duration;

public final class NumberingOutboxProcessor {
    private final NumberingOutboxStore store;
    private final NumberingOutboxPublisher publisher;
    private final Clock clock;
    private final String owner;
    private final int batchSize;
    private final int maxAttempts;

    public NumberingOutboxProcessor(NumberingOutboxStore store, NumberingOutboxPublisher publisher,
            Clock clock, String owner, int batchSize, int maxAttempts) {
        this.store = store; this.publisher = publisher; this.clock = clock; this.owner = owner;
        this.batchSize = batchSize; this.maxAttempts = maxAttempts;
    }

    public int runOnce() {
        var now = clock.instant();
        var events = store.claim(owner, now, now.plus(Duration.ofSeconds(30)), batchSize);
        for (var event : events) {
            try {
                publisher.publish(event);
                store.markPublished(event.id(), owner, clock.instant());
            } catch (Exception failure) {
                long seconds = Math.min(300, 1L << Math.min(event.attempts(), 8));
                store.markFailed(event.id(), owner, clock.instant().plusSeconds(seconds),
                        abbreviate(failure.getMessage()), maxAttempts);
            }
        }
        return events.size();
    }

    private static String abbreviate(String message) {
        if (message == null) return "publisher failure";
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
