package com.tiny.platform.infrastructure.scheduling.delegation;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SchedulingExecutionLeaseTest {
    private static final String HASH="a".repeat(64);
    @Test void supersededWorkerCannotCommitEvenWithSameInstanceAndDelegation() {
        var now=Instant.parse("2026-10-08T00:00:00Z"); var delegation=UUID.randomUUID();
        var old=new SchedulingExecutionLease(1,delegation,"service:scheduling","worker-a",2,now.plusSeconds(20),HASH);
        var replacement=new SchedulingExecutionLease(1,delegation,"service:scheduling","worker-b",3,now.plusSeconds(20),HASH);
        assertThrows(SecurityException.class,()->old.requireCurrent(replacement,now));
        assertThrows(SecurityException.class,()->old.requireCurrent(old,old.validUntil()));
        assertDoesNotThrow(()->replacement.requireCurrent(replacement,now));
    }
    @Test void identicalOwnerEpochDoesNotAuthorizeModifiedInputOrDelegation() {
        var until=Instant.now().plusSeconds(20); var id=UUID.randomUUID();
        var lease=new SchedulingExecutionLease(1,id,"service:scheduling","worker-a",2,until,HASH);
        assertThrows(SecurityException.class,()->lease.requireCurrent(new SchedulingExecutionLease(1,id,"service:scheduling","worker-a",2,until,"b".repeat(64)),Instant.now()));
        assertThrows(SecurityException.class,()->lease.requireCurrent(new SchedulingExecutionLease(1,UUID.randomUUID(),"service:scheduling","worker-a",2,until,HASH),Instant.now()));
    }
}
