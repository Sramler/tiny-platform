package com.tiny.platform.numbering.core;

import com.tiny.platform.numbering.api.GenerateNumberCommand;
import com.tiny.platform.numbering.api.NumberingFacade.Invocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.concurrent.Executors;
import static org.junit.jupiter.api.Assertions.*;

class NumberingInvocationContextTest {
    @AfterEach void clear() { NumberingInvocationContext.clear(); }

    @Test void commandCarriesAuditValuesWhileThreadContextRemainsIsolated() throws Exception {
        var audit = new Invocation("REST", "audit-actor", "correlation-1");
        var command = new GenerateNumberCommand("rule", "request", "invoice", "123", Map.of(), audit);
        NumberingInvocationContext.set(command.invocation());
        assertEquals(audit, NumberingInvocationContext.current());
        try (var executor = Executors.newSingleThreadExecutor()) {
            assertEquals(Invocation.embedded(), executor.submit(NumberingInvocationContext::current).get());
        }
        NumberingInvocationContext.clear();
        assertEquals(Invocation.embedded(), NumberingInvocationContext.current());
        assertEquals(audit, command.invocation());
    }

    @Test void absentCommandAuditUsesEmbeddedValueWithoutInventingActor() {
        var command = new GenerateNumberCommand("rule", "request", "invoice", "123", Map.of(), null);
        assertEquals(Invocation.embedded(), command.invocation());
        assertNull(command.invocation().actorId());
        assertNull(command.invocation().correlationId());
    }

    @Test void invalidAuditEnvelopeStillRejectsUnboundedAndMalformedValues() {
        assertThrows(IllegalArgumentException.class, () -> new Invocation("lowercase", null, null));
        assertThrows(IllegalArgumentException.class, () -> new Invocation("REST", "a".repeat(129), null));
        assertThrows(IllegalArgumentException.class, () -> new Invocation("REST", null, "c".repeat(129)));
    }
}
