package com.tiny.platform.kernel.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Minimal cross-context domain-event contract.
 *
 * <p>Payloads remain owned by their bounded context; this interface deliberately
 * has no Spring, persistence, transport, tenant, or authorization dependency.</p>
 */
public interface DomainEvent {

    UUID eventId();

    Instant occurredAt();
}
