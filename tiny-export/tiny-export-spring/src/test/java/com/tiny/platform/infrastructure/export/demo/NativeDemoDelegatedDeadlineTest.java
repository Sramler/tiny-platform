package com.tiny.platform.infrastructure.export.demo;

import com.tiny.platform.accesscontrol.domain.pbac.PolicyModel;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NativeDemoDelegatedDeadlineTest {
    private final Instant now=Instant.parse("2026-11-16T17:00:00Z");
    @Test void validDelegationIsNotArtificiallyExpiredAfterOneSecond() {
        var deadline=NativeDemoUsageAuthority.delegatedDeadline(now.plusSeconds(600),now.plusSeconds(300),List.of());
        assertEquals(now.plusSeconds(300),deadline);
        assertTrue(now.plusSeconds(4).isBefore(deadline));
        assertFalse(now.plusSeconds(300).isBefore(deadline));
    }
    @Test void originalCredentialAndDelegationAreNeverExtended() {
        assertEquals(now.plusSeconds(1),NativeDemoUsageAuthority.delegatedDeadline(now.plusSeconds(1),now.plusSeconds(300),List.of()));
        assertEquals(now,NativeDemoUsageAuthority.delegatedDeadline(now.plusSeconds(300),now,List.of()));
    }
    @Test void originalUserSourceDeadlineStillWins() {
        var grant=new PolicyModel.Grant("source","assignment","1481",new PolicyModel.Scope(PolicyModel.ScopeKind.PLATFORM,"platform"),
            "platform:demo:usage:create","native-demo-usage-row",new PolicyModel.Constant(true),now.minusSeconds(10),now.plusSeconds(2));
        assertEquals(now.plusSeconds(2),NativeDemoUsageAuthority.delegatedDeadline(now.plusSeconds(600),now.plusSeconds(300),List.of(grant)));
    }
}
