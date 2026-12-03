package com.tiny.platform.kernel.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DomainEventTest {

    @Test
    void keepsTransportNeutralIdentityAndOccurrenceTime() {
        UUID id = UUID.randomUUID();
        Instant occurredAt = Instant.parse("2026-08-31T00:00:00Z");
        DomainEvent event = new TestEvent(id, occurredAt);

        assertEquals(id, event.eventId());
        assertEquals(occurredAt, event.occurredAt());
    }

    private record TestEvent(UUID eventId, Instant occurredAt) implements DomainEvent {
    }
}
