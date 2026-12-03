package com.tiny.platform.numbering.core;

import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class NumberingOutboxProcessorTest {
    @Test void publishesAndAcknowledgesClaimedEvent() {
        var store = new FakeStore();
        var processor = new NumberingOutboxProcessor(store, event -> store.delivered.add(event.id()),
                Clock.fixed(Instant.parse("2026-08-29T00:00:00Z"), ZoneOffset.UTC), "node-a", 10, 3);
        assertEquals(1, processor.runOnce());
        assertEquals(List.of("event-1"), store.delivered);
        assertTrue(store.published);
    }

    @Test void retriesThenDeadLettersAtAttemptLimit() {
        var store = new FakeStore(); store.event = event(3);
        var processor = new NumberingOutboxProcessor(store, event -> { throw new Exception("down"); },
                Clock.fixed(Instant.parse("2026-08-29T00:00:00Z"), ZoneOffset.UTC), "node-a", 10, 3);
        processor.runOnce();
        assertEquals(3, store.failedMaxAttempts);
        assertEquals("down", store.error);
    }

    private static NumberingOutboxEvent event(int attempts) {
        return new NumberingOutboxEvent("event-1", "1", "LINKED", "ORDER", "42", "{}", "req", attempts, Instant.EPOCH);
    }
    private static final class FakeStore implements NumberingOutboxStore {
        NumberingOutboxEvent event = event(1); boolean published; int failedMaxAttempts; String error;
        final List<String> delivered = new ArrayList<>();
        public List<NumberingOutboxEvent> claim(String owner, Instant now, Instant until, int limit) { return List.of(event); }
        public void markPublished(String id, String owner, Instant now) { published = true; }
        public void markFailed(String id, String owner, Instant retryAt, String error, int max) { this.error=error; failedMaxAttempts=max; }
    }
}
